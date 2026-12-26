import { CommonModule } from '@angular/common';
import { ChangeDetectionStrategy, Component, computed, inject, OnInit, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { AuthService } from '../../core/auth/auth.service';
import { FacilityDirectory } from '../../core/organization/facility-directory.service';
import { PatientSummary, dayAndTime } from '../appointments/appointment.models';
import { AppointmentService, refusal } from '../appointments/appointment.service';
import {
  ITEM_STATUS_TEXT, PRESCRIPTION_STATUS_TEXT, Prescription, PrescriptionItem, QueueEntry, amount, remaining
} from './pharmacy.models';
import { PharmacyService } from './pharmacy.service';

const PRIORITY_STYLE: Record<string, string> = {
  STAT: 'bg-[#C0392B] text-white', URGENT: 'bg-[#E67E22] text-white', ROUTINE: 'bg-canvas text-slate'
};

/**
 * The dispensing counter: prescriptions from consultations, most urgent first.
 * A pharmacist verifies each item, or rejects it with a reason for the
 * prescriber, then dispenses. The batches shown are the ones the service will
 * take, first expiring first. A controlled medicine is dispensed by a second
 * pharmacist; the one who verified it sees why they cannot.
 */
@Component({
    changeDetection: ChangeDetectionStrategy.Eager,
    selector: 'selam-dispensing',
    imports: [CommonModule, FormsModule, RouterLink],
    template: `
    <div class="flex flex-col gap-5">
      <div class="flex flex-wrap gap-4 items-end justify-between">
        <div>
          <h1 class="font-display text-3xl font-bold tracking-tight mb-1">Pharmacy</h1>
          <p class="text-sm text-mute">{{ rows().length }} {{ rows().length === 1 ? 'prescription' : 'prescriptions' }}{{ waiting() ? ' waiting, most urgent first' : ' finished' }}</p>
        </div>
        <div class="flex gap-4">
          @if (canStock) { <a routerLink="/pharmacy/stock" class="text-sm font-semibold underline">Stock</a> }
          @if (canFormulary) { <a routerLink="/pharmacy/medicines" class="text-sm font-semibold underline">Formulary</a> }
        </div>
      </div>

      @if (error()) {
        <p role="alert" class="text-sm text-critical bg-[#FBEAE9] border border-[#F0C9C6] rounded-field px-3 py-2">{{ error() }}</p>
      }

      <div class="flex flex-wrap gap-2" role="tablist" aria-label="Prescriptions">
        @for (t of tabs; track t.open) {
          <button type="button" role="tab" [attr.aria-selected]="waiting() === t.open" (click)="setTab(t.open)"
                  class="min-h-[40px] px-3.5 rounded-field text-[12.5px] font-semibold border"
                  [class]="waiting() === t.open ? 'bg-brand-soft text-brand-deep border-brand' : 'bg-white text-slate border-line'">{{ t.label }}</button>
        }
      </div>

      <div class="flex flex-wrap gap-5 items-start">
        <div class="flex-[1_1_440px] min-w-0 bg-white border border-line rounded-card overflow-x-auto">
          <table class="w-full min-w-[520px] border-collapse text-sm">
            <thead>
              <tr class="bg-[#F7FAFB] text-left text-[11px] uppercase tracking-wider text-mute">
                <th scope="col" class="px-4 py-3 border-b border-line">Priority</th>
                <th scope="col" class="px-4 py-3 border-b border-line">Patient</th>
                <th scope="col" class="px-4 py-3 border-b border-line">Items</th>
                <th scope="col" class="px-4 py-3 border-b border-line">Prescribed</th>
              </tr>
            </thead>
            <tbody>
              @for (row of rows(); track row.id) {
                <tr class="cursor-pointer" [class.bg-brand-soft]="selected()?.id === row.id" (click)="open(row.id)">
                  <td class="px-4 py-3 border-b border-[#EEF3F5]">
                    <span class="inline-block px-2 py-0.5 rounded-full text-xs font-bold" [class]="priorityStyle(row.priority)">{{ row.priority }}</span>
                    @if (row.controlled) { <span class="ml-1 text-xs font-bold">Controlled</span> }
                  </td>
                  <td class="px-4 py-3 border-b border-[#EEF3F5]">
                    <button type="button" class="text-left font-semibold underline-offset-2 hover:underline" (click)="open(row.id); $event.stopPropagation()">
                      {{ patientName(row.patientId) }}
                    </button>
                    <div class="text-xs text-mute tabular-nums">{{ patients().get(row.patientId)?.medicalRecordNumber }}</div>
                  </td>
                  <td class="px-4 py-3 border-b border-[#EEF3F5]">
                    <div>{{ row.items }} {{ row.items === 1 ? 'item' : 'items' }}</div>
                    <div class="text-xs text-mute">
                      @if (waiting()) { {{ row.toVerify }} to verify · {{ row.toDispense }} to dispense } @else { {{ prescriptionText[row.status] }} }
                    </div>
                  </td>
                  <td class="px-4 py-3 border-b border-[#EEF3F5] text-slate tabular-nums">
                    {{ when(row.prescribedAt) }}
                    <div class="text-xs text-mute">{{ row.prescriberName }}</div>
                  </td>
                </tr>
              } @empty {
                <tr><td colspan="4" class="px-5 py-12 text-center text-sm text-slate">{{ loading() ? 'Loading…' : waiting() ? 'No prescriptions are waiting.' : 'Nothing finished yet.' }}</td></tr>
              }
            </tbody>
          </table>
        </div>

        @if (selected(); as rx) {
          <section class="flex-[1_1_460px] min-w-0 bg-white border border-line rounded-card p-5 flex flex-col gap-4" aria-label="Prescription">
            <div class="flex flex-wrap items-baseline gap-x-3 gap-y-1">
              <h2 class="text-lg font-bold mr-auto">{{ patientName(rx.patientId) }}</h2>
              <span class="text-sm text-slate">{{ prescriptionText[rx.status] }}</span>
            </div>
            <p class="text-sm text-slate">Prescribed {{ when(rx.prescribedAt) }}{{ rx.prescriberName ? ' by ' + rx.prescriberName : '' }}</p>

            <ul class="flex flex-col gap-4">
              @for (i of rx.items; track i.id) {
                <li class="flex flex-col gap-1.5 border-t border-line pt-3 text-sm" [attr.aria-label]="i.medicineName">
                  <div class="flex flex-wrap items-baseline gap-2">
                    <span class="font-semibold">{{ i.medicineName }}</span>
                    @if (i.controlled) { <span class="text-xs font-bold">Controlled</span> }
                    @if (i.priority !== 'ROUTINE') { <span class="text-xs font-bold">{{ i.priority }}</span> }
                    <span class="text-slate">· {{ itemText[i.status] }}</span>
                  </div>
                  <div class="text-slate">
                    {{ i.dose }}{{ i.route ? ' ' + i.route.toLowerCase() : '' }}, {{ i.frequency }}{{ i.durationDays ? ' for ' + i.durationDays + ' days' : '' }}
                    · {{ amount(i.quantity, i.unitOfIssue) }}{{ i.dispensedQuantity > 0 ? ', ' + i.dispensedQuantity + ' given' : '' }}
                  </div>
                  @if (i.instructions) { <div class="text-slate">Note: {{ i.instructions }}</div> }
                  @if (i.safetyOverrideReason) {
                    <div class="text-[#8A4B00]">The prescriber overrode an allergy warning: {{ i.safetyOverrideReason }}</div>
                  }
                  @if (i.rejectedReason) { <div class="text-critical">{{ i.rejectedReason }}</div> }
                  @if (i.verifiedByName) { <div class="text-xs text-mute">Verified by {{ i.verifiedByName }} {{ when(i.verifiedAt) }}</div> }
                  @if (i.onHand !== null && i.status !== 'REJECTED' && i.status !== 'DISPENSED') {
                    <div class="text-xs text-slate">
                      {{ i.onHand }} in usable stock{{ i.plan?.length ? ' · from ' : '' }}
                      @for (a of i.plan ?? []; track a.batchId; let last = $last) {
                        <span class="font-mono">{{ a.batchNumber }}</span> (exp {{ a.expiry }}, {{ a.quantity }}){{ last ? '' : ', ' }}
                      }
                    </div>
                  }

                  @if (i.status === 'PENDING') {
                    <div class="flex flex-wrap items-center gap-2">
                      <button type="button" (click)="verify(rx, i)" [disabled]="busy()"
                              class="min-h-[34px] px-3 rounded-control bg-brand text-white text-xs font-bold disabled:opacity-50">Verify</button>
                      <input [(ngModel)]="reasons[i.id]" [name]="'reason-' + i.id" [attr.name]="'reason-' + i.id" maxlength="500"
                             placeholder="Reason, if not dispensing" class="min-h-[34px] grow px-3 border border-line rounded-field text-sm" />
                      <button type="button" (click)="reject(rx, i)" [disabled]="busy() || !reasons[i.id]?.trim()"
                              class="min-h-[34px] px-3 rounded-control border border-line text-xs font-bold disabled:opacity-50">Reject</button>
                    </div>
                  }
                  @if (i.payment; as pay) {
                    @if (pay.basis === 'PAID') {
                      <div class="text-xs text-mute">Paid{{ pay.invoiceNumber ? ' on ' + pay.invoiceNumber : '' }} {{ when(pay.clearedAt) }}</div>
                    } @else if (pay.basis === 'DEFERRED') {
                      <div class="text-xs text-[#8A4B00]">Payment deferred by {{ pay.clearedByName }} {{ when(pay.clearedAt) }}: {{ pay.note }}</div>
                    }
                  }
                  @if (awaitingPayment(i)) {
                    <div class="flex flex-wrap items-center gap-2">
                      <p class="text-xs text-[#8A4B00]" role="note">Waiting for payment. Send the patient to the cashier; it can be given once the invoice is paid.</p>
                      <button type="button" (click)="refresh(rx)" [disabled]="busy()"
                              class="min-h-[30px] px-3 rounded-control border border-line text-xs font-semibold disabled:opacity-50">Check again</button>
                    </div>
                  }
                  @if (dispensable(i)) {
                    @if (mustWait(i)) {
                      <p class="text-xs text-[#8A4B00]">You verified this controlled medicine, so another pharmacist dispenses it.</p>
                    } @else {
                      <label class="flex items-center gap-2">
                        <input type="checkbox" [(ngModel)]="include[i.id]" [name]="'include-' + i.id" [attr.name]="'include-' + i.id" />
                        <span>Give</span>
                        <input type="number" min="0" step="any" [(ngModel)]="quantities[i.id]" [name]="'qty-' + i.id" [attr.name]="'qty-' + i.id"
                               class="min-h-[32px] w-24 px-2 border border-line rounded-field text-sm" />
                        <span class="text-slate">of {{ remaining(i) }} remaining</span>
                      </label>
                    }
                  }
                </li>
              }
            </ul>

            @if (anyDispensable(rx)) {
              <div class="flex flex-wrap items-center gap-3 border-t border-line pt-3">
                <label class="flex items-center gap-2 text-sm">
                  <input type="checkbox" [(ngModel)]="counselled" name="counselled" />
                  <span>The patient was told how to take these</span>
                </label>
                <button type="button" (click)="dispense(rx)" [disabled]="busy() || lines(rx).length === 0"
                        class="ml-auto min-h-[38px] px-4 rounded-control bg-brand text-white text-sm font-bold disabled:opacity-50">Dispense</button>
              </div>
            }

            @if (rx.dispensings.length) {
              <div class="flex flex-col gap-2 border-t border-line pt-3">
                <h3 class="text-xs uppercase tracking-wider text-mute">Given</h3>
                @for (d of rx.dispensings; track d.id) {
                  <div class="text-sm">
                    <div class="text-slate">{{ when(d.dispensedAt) }} by {{ d.dispensedByName }}{{ d.checkedByName ? ', checked by ' + d.checkedByName : '' }}{{ d.counselled ? ' · counselled' : '' }}</div>
                    <ul class="text-xs">
                      @for (l of d.lines; track $index) {
                        <li>{{ l.medicineName }}: {{ l.quantity }} from <span class="font-mono">{{ l.batchNumber }}</span> (exp {{ l.expiryDate }})</li>
                      }
                    </ul>
                  </div>
                }
              </div>
            }
          </section>
        }
      </div>
    </div>
  `
})
export class DispensingComponent implements OnInit {
  private readonly pharmacy = inject(PharmacyService);
  private readonly appointments = inject(AppointmentService);
  private readonly auth = inject(AuthService);
  private readonly directory = inject(FacilityDirectory);

  readonly canStock = this.auth.hasPermission('stock.manage');
  readonly canFormulary = this.auth.hasPermission('formulary.manage');
  readonly tabs = [{ open: true, label: 'Waiting' }, { open: false, label: 'Finished' }];
  readonly itemText = ITEM_STATUS_TEXT;
  readonly prescriptionText = PRESCRIPTION_STATUS_TEXT;
  readonly amount = amount;
  readonly remaining = remaining;

  readonly waiting = signal(true);
  readonly rows = signal<QueueEntry[]>([]);
  readonly patients = signal<Map<string, PatientSummary>>(new Map());
  readonly selected = signal<Prescription | null>(null);
  readonly busy = signal(false);
  readonly loading = signal(false);
  readonly error = signal<string | null>(null);
  private readonly zone = computed(() => {
    const id = this.auth.facilityId();
    return id ? this.directory.byId().get(id)?.timeZone : undefined;
  });

  reasons: Record<string, string> = {};
  include: Record<string, boolean> = {};
  quantities: Record<string, number | null> = {};
  counselled = false;

  ngOnInit(): void {
    this.load();
  }

  setTab(open: boolean): void {
    this.waiting.set(open);
    this.selected.set(null);
    this.load();
  }

  load(): void {
    this.loading.set(true);
    this.pharmacy.queue(this.waiting()).subscribe({
      next: (rows) => { this.loading.set(false); this.rows.set(rows); this.lookUp(rows.map((r) => r.patientId)); },
      error: (e) => { this.loading.set(false); this.error.set(refusal(e)); }
    });
  }

  open(id: string): void {
    this.error.set(null);
    this.pharmacy.prescription(id).subscribe({ next: (rx) => this.show(rx), error: (e) => this.error.set(refusal(e)) });
  }

  verify(rx: Prescription, i: PrescriptionItem): void {
    this.act(this.pharmacy.verify(rx.id, i.id));
  }

  reject(rx: Prescription, i: PrescriptionItem): void {
    this.act(this.pharmacy.reject(rx.id, i.id, (this.reasons[i.id] ?? '').trim()));
  }

  dispense(rx: Prescription): void {
    this.act(this.pharmacy.dispense(rx.id, this.lines(rx), this.counselled), () => { this.counselled = false; });
  }

  /** The items ticked, with a quantity. */
  lines(rx: Prescription): { itemId: string; quantity: number }[] {
    return rx.items
      .filter((i) => this.dispensable(i) && !this.mustWait(i) && this.include[i.id] && Number(this.quantities[i.id]) > 0)
      .map((i) => ({ itemId: i.id, quantity: Number(this.quantities[i.id]) }));
  }

  /** Verified, with something left to give, and paid for (or released by billing). */
  dispensable(i: PrescriptionItem): boolean {
    return this.verified(i) && i.payment !== null;
  }

  /** Verified, but the patient has not paid yet: the service refuses to give it out. */
  awaitingPayment(i: PrescriptionItem): boolean {
    return this.verified(i) && i.payment === null;
  }

  private verified(i: PrescriptionItem): boolean {
    return i.status === 'VERIFIED' || i.status === 'PARTIALLY_DISPENSED';
  }

  /** Reads the prescription again, as the cashier may have taken payment since. */
  refresh(rx: Prescription): void {
    this.act(this.pharmacy.prescription(rx.id));
  }

  anyDispensable(rx: Prescription): boolean {
    return rx.items.some((i) => this.dispensable(i) && !this.mustWait(i));
  }

  /** The service refuses this too; the screen says so before anyone tries. */
  mustWait(i: PrescriptionItem): boolean {
    return i.controlled && i.verifiedBy === this.auth.currentUser()?.userId;
  }

  patientName(id: string): string {
    const p = this.patients().get(id);
    return p?.fullName ?? (p?.restricted ? 'Restricted record' : 'Patient');
  }

  priorityStyle(priority: string): string {
    return PRIORITY_STYLE[priority] ?? '';
  }

  when(instant: string | null): string {
    return instant ? dayAndTime(instant, this.zone()) : '';
  }

  private act(request: ReturnType<PharmacyService['prescription']>, after?: () => void): void {
    this.busy.set(true);
    this.error.set(null);
    request.subscribe({
      next: (rx) => { this.busy.set(false); this.show(rx); after?.(); this.load(); },
      error: (e) => { this.busy.set(false); this.error.set(refusal(e)); }
    });
  }

  /** Offers what remains of each item, up to what is in usable stock. */
  private show(rx: Prescription): void {
    if (this.selected()?.id !== rx.id) {
      this.reasons = {};
      this.counselled = false;
    }
    this.selected.set(rx);
    this.lookUp([rx.patientId]);
    this.include = {};
    this.quantities = {};
    for (const i of rx.items.filter((x) => this.dispensable(x))) {
      const offer = Math.min(remaining(i), Number(i.onHand ?? 0));
      this.quantities[i.id] = offer > 0 ? offer : null;
      this.include[i.id] = offer > 0;
    }
  }

  private lookUp(ids: string[]): void {
    const missing = ids.filter((id) => !this.patients().has(id));
    if (!missing.length) return;
    this.appointments.patients(missing).subscribe({
      next: (found) => this.patients.update((m) => new Map([...m, ...found])),
      error: () => undefined
    });
  }
}
