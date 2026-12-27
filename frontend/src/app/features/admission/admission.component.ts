import { CommonModule } from '@angular/common';
import { ChangeDetectionStrategy, Component, computed, inject, OnInit, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { Observable } from 'rxjs';
import { AuthService } from '../../core/auth/auth.service';
import { AppointmentService, refusal } from '../appointments/appointment.service';
import { Admission, DESTINATIONS, Ward } from './admission.models';
import { AdmissionService } from './admission.service';

/**
 * One inpatient stay: where the patient has lain, moves between beds, and the
 * three steps to discharge. The doctor signs the summary; billing clears the
 * bill (a deferral needs a supervisor); the nurse discharges, and the bed goes
 * to cleaning. Each step shows who did it; nothing here is skipped.
 */
@Component({
    changeDetection: ChangeDetectionStrategy.Eager,
    selector: 'selam-admission',
    imports: [CommonModule, FormsModule, RouterLink],
    template: `
    <div class="flex flex-col gap-5 max-w-4xl">
      <a routerLink="/wards" class="text-sm text-brand-deep underline">Back to the bed board</a>
      @if (error()) { <p role="alert" class="text-sm text-critical">{{ error() }}</p> }
      @if (a(); as a) {
        <div class="flex flex-wrap items-baseline gap-3">
          <h1 class="font-display text-2xl font-bold mr-auto">{{ patientName() }}</h1>
          <span class="text-sm font-bold">{{ statusText[a.status] }}</span>
        </div>
        <section class="bg-white border border-line rounded-card p-4 flex flex-col gap-2 text-sm" aria-label="Stay">
          <p><span class="font-semibold">Reason:</span> {{ a.reason }}</p>
          <p>Admitted {{ a.admittedAt | date: 'd MMM y, HH:mm' }} by {{ a.admittedByName }} · attending {{ a.attendingDoctorName }}</p>
          @if (a.current; as c) { <p class="font-semibold">Now in {{ c.wardName }}, bed {{ c.bedLabel }}</p> }
          @if (a.status !== 'DISCHARGED' && (can('observation.record') || can('medication.administer'))) {
            <a [routerLink]="['/nursing/patients', a.patientId]" class="text-brand-deep underline font-semibold">Observations and medicines</a>
          }
          <h2 class="font-bold mt-2">Beds</h2>
          <ul class="flex flex-col gap-1">
            @for (s of a.stays; track s.from) {
              <li>{{ s.wardName }}, bed {{ s.bedLabel }}: {{ s.from | date: 'd MMM, HH:mm' }} to {{ s.to ? (s.to | date: 'd MMM, HH:mm') : 'now' }}</li>
            }
          </ul>
          @for (t of a.transfers; track t.at) {
            <p class="text-slate">Moved from {{ t.fromBed }} to {{ t.toBed }} by {{ t.transferredByName }}: {{ t.reason }}</p>
          }
        </section>

        @if (a.status !== 'DISCHARGED' && can('admission.manage')) {
          <form class="bg-white border border-line rounded-card p-4 flex flex-wrap items-end gap-3 text-sm" (ngSubmit)="transfer()"
                aria-label="Move to another bed">
            <h2 class="font-bold w-full">Move to another bed</h2>
            <label class="flex flex-col gap-1">Bed
              <select name="bed" [(ngModel)]="toBed" class="px-3 py-2 border border-line rounded-field">
                <option value="">Choose a free bed</option>
                @for (b of freeBeds(); track b.id) { <option [value]="b.id">{{ b.ward }}, bed {{ b.label }}</option> }
              </select>
            </label>
            <label class="flex flex-col gap-1 grow">Why
              <input name="transferReason" [(ngModel)]="transferReason" maxlength="400" class="px-3 py-2 border border-line rounded-field" />
            </label>
            <button type="submit" [disabled]="busy() || !toBed || transferReason.trim().length < 5"
                    class="min-h-[40px] px-4 rounded-field border border-brand text-brand-deep font-bold disabled:opacity-50">Move</button>
          </form>
        }

        <section class="bg-white border border-line rounded-card p-4 flex flex-col gap-3 text-sm" aria-label="Discharge">
          <h2 class="font-bold">Discharge</h2>
          <div class="flex flex-col gap-2">
            <h3 class="font-semibold">1. Discharge summary</h3>
            @if (a.summarySignedAt) {
              <p class="whitespace-pre-line">{{ a.dischargeSummary }}</p>
              <p class="text-slate">Signed by {{ a.summarySignedByName }}, {{ a.summarySignedAt | date: 'd MMM y, HH:mm' }}</p>
            } @else if (a.status !== 'DISCHARGED' && can('encounter.sign')) {
              <label for="summary" class="sr-only">Discharge summary</label>
              <textarea id="summary" name="summary" [(ngModel)]="summary" rows="5" maxlength="20000"
                        placeholder="Course in hospital, treatment, condition at discharge, medicines and follow-up"
                        class="px-3 py-2 border border-line rounded-field"></textarea>
              <p class="text-slate">Once signed, the summary is kept as written.</p>
              <button type="button" (click)="sign()" [disabled]="busy() || summary.trim().length < 20"
                      class="self-start min-h-[40px] px-4 rounded-field bg-brand text-white font-bold disabled:opacity-50">Sign summary</button>
            } @else { <p class="text-slate">Waiting for the doctor's signed summary.</p> }
          </div>
          <div class="flex flex-col gap-2">
            <h3 class="font-semibold">2. Bill</h3>
            @if (a.clearedAt) {
              <p>{{ a.clearanceBasis === 'PAID' ? 'Settled' : 'Deferred' }} ({{ a.clearanceReference }}), recorded by {{ a.clearedByName }}, {{ a.clearedAt | date: 'd MMM, HH:mm' }}</p>
            } @else if (a.status !== 'DISCHARGED' && canClear()) {
              <p class="text-slate">Bed days are not charged automatically yet: check the patient's invoices at the cashier before you record this.</p>
              <div class="flex flex-wrap items-end gap-3">
                <label class="flex flex-col gap-1">Basis
                  <select name="basis" [(ngModel)]="basis" class="px-3 py-2 border border-line rounded-field">
                    <option value="PAID">Paid in full</option>
                    @if (can('billing.approve')) { <option value="DEFERRED">Deferred by supervisor</option> }
                  </select>
                </label>
                <label class="flex flex-col gap-1 grow">{{ basis === 'PAID' ? 'Invoice or receipt number' : 'Why, and the arrangement' }}
                  <input name="reference" [(ngModel)]="reference" maxlength="300" class="px-3 py-2 border border-line rounded-field" />
                </label>
                <button type="button" (click)="clear()" [disabled]="busy() || reference.trim().length < 3"
                        class="min-h-[40px] px-4 rounded-field bg-brand text-white font-bold disabled:opacity-50">Record</button>
              </div>
            } @else { <p class="text-slate">Waiting for billing to clear the bill.</p> }
          </div>
          <div class="flex flex-col gap-2">
            <h3 class="font-semibold">3. Discharge</h3>
            @if (a.dischargedAt) {
              <p>{{ destinationText(a.destination) }}, discharged by {{ a.dischargedByName }}, {{ a.dischargedAt | date: 'd MMM y, HH:mm' }}</p>
            } @else if (can('admission.manage')) {
              <div class="flex flex-wrap items-end gap-3">
                <label class="flex flex-col gap-1">Destination
                  <select name="destination" [(ngModel)]="destination" class="px-3 py-2 border border-line rounded-field">
                    @for (d of destinations; track d.value) { <option [value]="d.value">{{ d.label }}</option> }
                  </select>
                </label>
                <button type="button" (click)="discharge()" [disabled]="busy() || !a.summarySignedAt || !a.clearedAt"
                        class="min-h-[40px] px-4 rounded-field bg-brand text-white font-bold disabled:opacity-50">Discharge</button>
              </div>
            }
          </div>
        </section>
      }
    </div>
  `
})
export class AdmissionComponent implements OnInit {
  private readonly adt = inject(AdmissionService);
  private readonly patients = inject(AppointmentService);
  private readonly auth = inject(AuthService);
  private readonly route = inject(ActivatedRoute);

  readonly a = signal<Admission | null>(null);
  readonly wards = signal<Ward[]>([]);
  readonly patientName = signal('Patient');
  readonly busy = signal(false);
  readonly error = signal<string | null>(null);
  readonly freeBeds = computed(() => this.wards().flatMap((w) =>
    w.beds.filter((b) => b.status === 'FREE' && !b.occupant).map((b) => ({ id: b.id, label: b.label, ward: w.name }))));

  readonly statusText = { ADMITTED: 'Admitted', DISCHARGE_PLANNED: 'Discharge planned', DISCHARGED: 'Discharged' };
  readonly destinations = DESTINATIONS;
  toBed = '';
  transferReason = '';
  summary = '';
  basis: 'PAID' | 'DEFERRED' = 'PAID';
  reference = '';
  destination = 'HOME';

  ngOnInit(): void {
    this.load();
  }

  can(permission: string): boolean {
    return this.auth.hasPermission(permission);
  }

  canClear(): boolean {
    return this.can('billing.collect') || this.can('billing.approve');
  }

  destinationText(d?: string | null): string {
    return DESTINATIONS.find((x) => x.value === d)?.label ?? 'Discharged';
  }

  load(): void {
    const id = this.route.snapshot.paramMap.get('id') ?? '';
    this.adt.admission(id).subscribe({
      next: (a) => {
        this.a.set(a);
        this.patients.patients([a.patientId]).subscribe({
          next: (m) => {
            const p = m.get(a.patientId);
            this.patientName.set(p?.restricted ? 'Restricted patient' : (p?.fullName ?? 'Patient'));
          },
          error: () => undefined
        });
        if (a.status !== 'DISCHARGED' && this.can('admission.manage')) {
          this.adt.board().subscribe({ next: (w) => this.wards.set(w), error: () => undefined });
        }
      },
      error: (e) => this.error.set(refusal(e))
    });
  }

  transfer(): void {
    this.act(this.adt.transfer(this.id(), this.toBed, this.transferReason.trim()), () => {
      this.toBed = '';
      this.transferReason = '';
    });
  }

  sign(): void {
    this.act(this.adt.signSummary(this.id(), this.summary.trim()), () => (this.summary = ''));
  }

  clear(): void {
    this.act(this.adt.clear(this.id(), this.basis, this.reference.trim()), () => (this.reference = ''));
  }

  discharge(): void {
    this.act(this.adt.discharge(this.id(), this.destination), () => undefined);
  }

  private id(): string {
    return this.a()?.id ?? '';
  }

  private act(call: Observable<Admission>, done: () => void): void {
    this.busy.set(true);
    this.error.set(null);
    call.subscribe({
      next: (a) => {
        this.busy.set(false);
        this.a.set(a);
        done();
        if (a.status !== 'DISCHARGED' && this.can('admission.manage')) {
          this.adt.board().subscribe({ next: (w) => this.wards.set(w), error: () => undefined });
        }
      },
      error: (e) => {
        this.busy.set(false);
        this.error.set(refusal(e));
      }
    });
  }
}
