import { CommonModule } from '@angular/common';
import { ChangeDetectionStrategy, Component, inject, Input, OnChanges, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { refusal } from '../appointments/appointment.service';
import { Admission, AdmissionRequest, Urgency, WARD_TYPES, WardType, wardTypeLabel } from './admission.models';
import { AdmissionService } from './admission.service';

/**
 * In a consultation: the doctor asks for the patient to be admitted. The
 * ward nurses see the request on the bed board and choose the bed.
 */
@Component({
    changeDetection: ChangeDetectionStrategy.Eager,
    selector: 'selam-admission-request',
    imports: [CommonModule, FormsModule, RouterLink],
    template: `
    <section class="bg-white border border-line rounded-card p-4 flex flex-col gap-3 text-sm" aria-label="Admission">
      <h2 class="font-bold">Admission</h2>
      @if (error()) { <p role="alert" class="text-critical">{{ error() }}</p> }
      @if (live(); as a) {
        <p>Admitted{{ a.current ? ' to ' + a.current.wardName + ', bed ' + a.current.bedLabel : '' }}.
          <a [routerLink]="['/admissions', a.id]" class="text-brand-deep underline">Open the stay</a></p>
      } @else if (sent()) {
        <p role="status">Admission asked for: {{ wardLabel(sent()!.wardType) }}, {{ sent()!.urgency.toLowerCase() }}. The ward will choose the bed.</p>
      } @else if (open) {
        <div class="flex flex-wrap items-end gap-3">
          <label class="flex flex-col gap-1">Ward
            <select name="wardType" [(ngModel)]="wardType" class="px-3 py-2 border border-line rounded-field">
              @for (t of wardTypes; track t.value) { <option [value]="t.value">{{ t.label }}</option> }
            </select>
          </label>
          <label class="flex flex-col gap-1">Urgency
            <select name="urgency" [(ngModel)]="urgency" class="px-3 py-2 border border-line rounded-field">
              <option value="ROUTINE">Routine</option>
              <option value="URGENT">Urgent</option>
              <option value="EMERGENCY">Emergency</option>
            </select>
          </label>
          <label class="flex flex-col gap-1 grow">Reason for admission
            <input name="admitReason" [(ngModel)]="reason" maxlength="2000" class="px-3 py-2 border border-line rounded-field" />
          </label>
          <button type="button" (click)="ask()" [disabled]="busy() || reason.trim().length < 5"
                  class="min-h-[40px] px-4 rounded-field border border-brand text-brand-deep font-bold disabled:opacity-50">Ask for admission</button>
        </div>
      } @else { <p class="text-slate">Not admitted.</p> }
    </section>
  `
})
export class AdmissionRequestComponent implements OnChanges {
  private readonly adt = inject(AdmissionService);

  @Input({ required: true }) patientId!: string;
  @Input({ required: true }) encounterId!: string;
  @Input() open = false;

  readonly live = signal<Admission | null>(null);
  readonly sent = signal<AdmissionRequest | null>(null);
  readonly busy = signal(false);
  readonly error = signal<string | null>(null);
  readonly wardTypes = WARD_TYPES;
  wardType: WardType = 'MEDICAL';
  urgency: Urgency = 'URGENT';
  reason = '';

  ngOnChanges(): void {
    this.adt.ofPatient(this.patientId).subscribe({
      next: (list) => this.live.set(list.find((a) => a.status !== 'DISCHARGED') ?? null),
      error: () => undefined
    });
  }

  wardLabel(t: string): string {
    return wardTypeLabel(t);
  }

  ask(): void {
    this.busy.set(true);
    this.error.set(null);
    this.adt.request(this.patientId, this.encounterId, this.wardType, this.urgency, this.reason.trim()).subscribe({
      next: (r) => {
        this.busy.set(false);
        this.sent.set(r);
      },
      error: (e) => {
        this.busy.set(false);
        this.error.set(refusal(e));
      }
    });
  }
}
