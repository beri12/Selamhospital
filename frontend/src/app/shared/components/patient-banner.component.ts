import { CommonModule } from '@angular/common';
import { ChangeDetectionStrategy, Component, Input } from '@angular/core';
import { Patient } from '../models/api.models';

/**
 * The pinned patient banner. It is on every clinical screen so that nobody has
 * to remember who they are charting, and the allergy chip is the first thing
 * the eye reaches.
 */
@Component({
  changeDetection: ChangeDetectionStrategy.Eager,
  selector: 'selam-patient-banner',
  standalone: true,
  imports: [CommonModule],
  template: `
    <div class="bg-white border border-line rounded-card px-5 py-3.5 flex flex-wrap items-center gap-4">
      <div class="w-12 h-12 rounded-full bg-ink text-white flex items-center justify-center text-base font-bold shrink-0">
        {{ initials }}
      </div>
      <div class="min-w-[180px]">
        <div class="text-lg font-bold">{{ patient.fullName }}</div>
        <div class="text-[12.5px] text-mute tabular-nums">
          {{ patient.ageYears }} y, {{ patient.sex | titlecase }} &nbsp;{{ mrn }}
        </div>
      </div>

      @for (allergy of allergies; track allergy) {
        <span role="alert"
              class="inline-flex items-center gap-2 px-3 py-1.5 rounded-full text-xs font-bold
                     text-critical bg-danger-soft border border-danger/30">
          <svg width="13" height="13" viewBox="0 0 24 24" fill="#B3261E" aria-hidden="true">
            <path d="M12 3L2 20h20L12 3z"></path>
          </svg>
          {{ allergy }}
        </span>
      }

      @if (insurance) {
        <span class="px-3 py-1.5 rounded-full text-xs font-bold text-brand-deep bg-brand-soft border border-brand/25">
          {{ insurance }}
        </span>
      }
    </div>
  `
})
export class PatientBannerComponent {
  @Input({ required: true }) patient!: Patient;
  @Input() allergies: string[] = [];
  @Input() insurance?: string;

  get initials(): string {
    return `${this.patient.firstName?.[0] ?? ''}${this.patient.lastName?.[0] ?? ''}`.toUpperCase();
  }

  get mrn(): string {
    return this.patient.identifiers.find((i) => i.type === 'MRN')?.value ?? '';
  }
}
