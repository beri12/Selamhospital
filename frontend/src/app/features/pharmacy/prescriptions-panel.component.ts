import { CommonModule } from '@angular/common';
import { ChangeDetectionStrategy, Component, inject, Input, OnChanges, OnDestroy, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { AuthService } from '../../core/auth/auth.service';
import { dayAndTime } from '../appointments/appointment.models';
import { refusal } from '../appointments/appointment.service';
import { refusalCode } from '../clinical/consultation.service';
import {
  ITEM_STATUS_TEXT, MedicationOrder, Medicine, Prescription, Priority, ROUTES, amount, medicineName
} from './pharmacy.models';
import { PharmacyService } from './pharmacy.service';

/**
 * Prescriptions in a consultation: the doctor prescribes from the pharmacy's
 * formulary with dose, frequency and quantity, and follows what the pharmacy
 * verified and gave. When the allergy check blocks a medicine, it can only go
 * ahead with a written reason. An order reaches the pharmacy a moment after
 * it is placed; until then it shows as being sent.
 */
@Component({
    changeDetection: ChangeDetectionStrategy.Eager,
    selector: 'selam-prescriptions',
    imports: [CommonModule, FormsModule],
    template: `
    <section class="bg-white border border-line rounded-card p-4 flex flex-col gap-3" aria-label="Prescriptions">
      <h2 class="text-sm font-bold">Prescriptions</h2>
      @if (error()) { <p role="alert" class="text-sm text-critical">{{ error() }}</p> }
      @if (warning()) { <p role="status" class="text-sm text-[#8A4B00]">{{ warning() }}</p> }

      @if (sending().length === 0 && !prescription()?.items?.length) { <p class="text-sm text-slate">Nothing prescribed.</p> }
      <ul class="flex flex-col gap-2.5">
        @for (o of sending(); track o.id) {
          <li class="text-sm"><span class="font-semibold">{{ o.itemName }}</span> <span class="text-slate">· sending to the pharmacy…</span></li>
        }
        @for (i of prescription()?.items ?? []; track i.id) {
          <li class="text-sm flex flex-col gap-0.5" [attr.aria-label]="i.medicineName">
            <div class="flex flex-wrap items-baseline gap-2">
              <span class="font-semibold">{{ i.medicineName }}</span>
              @if (i.controlled) { <span class="text-xs font-bold">Controlled</span> }
              <span class="text-slate">· {{ statusText[i.status] }}</span>
            </div>
            <div class="text-slate">
              {{ i.dose }}{{ i.route ? ' ' + i.route.toLowerCase() : '' }}, {{ i.frequency }}{{ i.durationDays ? ' for ' + i.durationDays + ' days' : '' }}
              · {{ amount(i.quantity, i.unitOfIssue) }}{{ i.dispensedQuantity > 0 ? ', ' + i.dispensedQuantity + ' given' : '' }}
            </div>
            @if (i.rejectedReason) { <div class="text-critical">{{ i.rejectedReason }}</div> }
            @if (i.safetyOverrideReason) { <div class="text-xs text-[#8A4B00]">Allergy check overridden: {{ i.safetyOverrideReason }}</div> }
          </li>
        }
      </ul>
      @if (prescription()?.dispensings?.length) {
        <p class="text-xs text-slate">
          @for (d of prescription()!.dispensings; track d.id; let last = $last) {
            Given {{ when(d.dispensedAt) }} by {{ d.dispensedByName }}{{ d.checkedByName ? ', checked by ' + d.checkedByName : '' }}{{ last ? '' : '; ' }}
          }
        </p>
      }

      @if (open && canPrescribe) {
        <form (ngSubmit)="prescribe()" class="flex flex-col gap-3 border-t border-line pt-3">
          <div class="flex flex-wrap items-end gap-3">
            <label class="flex flex-col gap-1 grow min-w-[220px]">
              <span class="text-xs text-slate">Medicine</span>
              <select [(ngModel)]="medicineId" name="rxMedicine" (ngModelChange)="override = ''; blocked.set(null)"
                      class="min-h-[36px] px-2 border border-line rounded-field text-sm bg-white">
                <option [ngValue]="null">Choose from the formulary</option>
                @for (m of medicines(); track m.id) { <option [ngValue]="m.id">{{ name(m) }}{{ m.controlled ? ' (controlled)' : '' }}</option> }
              </select>
            </label>
            <label class="flex flex-col gap-1">
              <span class="text-xs text-slate">Dose</span>
              <input [(ngModel)]="dose" name="rxDose" maxlength="120" placeholder="1 capsule" class="min-h-[36px] w-32 px-3 border border-line rounded-field text-sm" />
            </label>
            <label class="flex flex-col gap-1">
              <span class="text-xs text-slate">Route</span>
              <select [(ngModel)]="route" name="rxRoute" class="min-h-[36px] px-2 border border-line rounded-field text-sm bg-white">
                @for (r of routes; track r) { <option [value]="r">{{ r }}</option> }
              </select>
            </label>
            <label class="flex flex-col gap-1 grow min-w-[160px]">
              <span class="text-xs text-slate">How often</span>
              <input [(ngModel)]="frequency" name="rxFrequency" maxlength="120" placeholder="Three times a day" class="min-h-[36px] px-3 border border-line rounded-field text-sm" />
            </label>
          </div>
          <div class="flex flex-wrap items-end gap-3">
            <label class="flex flex-col gap-1">
              <span class="text-xs text-slate">Days</span>
              <input type="number" min="1" [(ngModel)]="durationDays" name="rxDays" class="min-h-[36px] w-20 px-3 border border-line rounded-field text-sm" />
            </label>
            <label class="flex flex-col gap-1">
              <span class="text-xs text-slate">Quantity to supply{{ unit() ? ' (' + unit() + ')' : '' }}</span>
              <input type="number" min="0" step="any" [(ngModel)]="quantity" name="rxQuantity" class="min-h-[36px] w-28 px-3 border border-line rounded-field text-sm" />
            </label>
            <label class="flex flex-col gap-1">
              <span class="text-xs text-slate">Priority</span>
              <select [(ngModel)]="priority" name="rxPriority" class="min-h-[36px] px-2 border border-line rounded-field text-sm bg-white">
                <option value="ROUTINE">Routine</option><option value="URGENT">Urgent</option><option value="STAT">Stat</option>
              </select>
            </label>
            <label class="flex flex-col gap-1 grow">
              <span class="text-xs text-slate">Note for the pharmacy (optional)</span>
              <input [(ngModel)]="instructions" name="rxNote" maxlength="500" class="min-h-[36px] px-3 border border-line rounded-field text-sm" />
            </label>
          </div>
          @if (blocked()) {
            <div class="flex flex-col gap-1 border border-[#F0C9C6] bg-[#FBEAE9] rounded-field p-3">
              <p class="text-sm text-critical">{{ blocked() }}</p>
              <label class="flex flex-col gap-1">
                <span class="text-xs text-slate">To prescribe it anyway, say why. The reason is kept on the order.</span>
                <input [(ngModel)]="override" name="rxOverride" maxlength="500" class="min-h-[36px] px-3 border border-line rounded-field text-sm bg-white" />
              </label>
            </div>
          }
          <div>
            <button type="submit" [disabled]="busy() || !ready() || (blocked() !== null && !override.trim())"
                    class="min-h-[36px] px-4 rounded-control border border-line text-xs font-bold disabled:opacity-50">
              {{ blocked() ? 'Prescribe with this reason' : 'Prescribe' }}
            </button>
          </div>
        </form>
        @if (medicines().length === 0) { <p class="text-xs text-slate">The pharmacy has not listed any medicines yet.</p> }
      }
    </section>
  `
})
export class PrescriptionsPanelComponent implements OnChanges, OnDestroy {
  private readonly pharmacy = inject(PharmacyService);
  private readonly auth = inject(AuthService);

  @Input({ required: true }) encounterId!: string;
  @Input() open = false;
  @Input() zone: string | undefined;

  readonly canPrescribe = this.auth.hasPermission('prescription.write') && this.auth.hasPermission('order.place');
  readonly statusText = ITEM_STATUS_TEXT;
  readonly routes = ROUTES;
  readonly amount = amount;
  readonly prescription = signal<Prescription | null>(null);
  readonly sending = signal<MedicationOrder[]>([]);
  readonly medicines = signal<Medicine[]>([]);
  readonly busy = signal(false);
  readonly error = signal<string | null>(null);
  readonly warning = signal<string | null>(null);
  readonly blocked = signal<string | null>(null);

  medicineId: string | null = null;
  dose = '';
  route = 'ORAL';
  frequency = '';
  durationDays: number | null = null;
  quantity: number | null = null;
  priority: Priority = 'ROUTINE';
  instructions = '';
  override = '';
  private loadedFor: string | null = null;
  private timer: ReturnType<typeof setTimeout> | null = null;
  private tries = 0;

  ngOnChanges(): void {
    if (this.encounterId && this.loadedFor !== this.encounterId) {
      this.loadedFor = this.encounterId;
      this.refresh();
      if (this.canPrescribe && this.medicines().length === 0) {
        this.pharmacy.medicines(true).subscribe({ next: (m) => this.medicines.set(m), error: () => undefined });
      }
    }
  }

  ngOnDestroy(): void {
    if (this.timer) clearTimeout(this.timer);
  }

  name(m: Medicine): string {
    return medicineName(m);
  }

  unit(): string {
    const m = this.medicines().find((x) => x.id === this.medicineId);
    return m ? m.unitOfIssue.toLowerCase() : '';
  }

  ready(): boolean {
    return !!this.medicineId && !!this.dose.trim() && !!this.frequency.trim() && !!this.quantity && this.quantity > 0;
  }

  prescribe(): void {
    const m = this.medicines().find((x) => x.id === this.medicineId);
    if (!m || !this.ready()) return;
    this.busy.set(true);
    this.error.set(null);
    this.warning.set(null);
    this.pharmacy.prescribe(this.encounterId, {
      itemCode: m.code, itemName: medicineName(m), dose: this.dose.trim(), route: this.route, frequency: this.frequency.trim(),
      durationDays: this.durationDays || null, quantity: this.quantity!, priority: this.priority,
      instructions: this.instructions.trim() || null, safetyOverrideReason: this.blocked() ? this.override.trim() : null
    }).subscribe({
      next: (order) => {
        this.busy.set(false);
        this.warning.set(order.warning);
        this.blocked.set(null);
        this.medicineId = null;
        this.dose = '';
        this.frequency = '';
        this.durationDays = null;
        this.quantity = null;
        this.priority = 'ROUTINE';
        this.instructions = '';
        this.override = '';
        this.tries = 0;
        this.refresh();
      },
      error: (e) => {
        this.busy.set(false);
        if (refusalCode(e) === 'PRESCRIBING_BLOCKED') {
          this.blocked.set(refusal(e));
        } else {
          this.error.set(refusal(e));
        }
      }
    });
  }

  when(instant: string | null): string {
    return instant ? dayAndTime(instant, this.zone) : '';
  }

  /** Reads both sides; while an order has not reached the pharmacy, looks again shortly, a few times. */
  private refresh(): void {
    const id = this.encounterId;
    this.pharmacy.ofEncounter(id).subscribe({
      next: (rx) => {
        this.prescription.set(rx);
        this.pharmacy.medicationOrders(id).subscribe({
          next: (orders) => {
            const arrived = new Set((rx?.items ?? []).map((i) => i.clinicalOrderId));
            const waiting = orders.filter((o) => !arrived.has(o.id));
            this.sending.set(waiting);
            if (waiting.length && this.tries++ < 10) {
              this.timer = setTimeout(() => this.refresh(), 2000);
            }
          },
          error: () => undefined
        });
      },
      error: (e) => this.error.set(refusal(e))
    });
  }
}
