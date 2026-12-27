import { ChangeDetectionStrategy, Component, inject, model, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { AuthService } from '../../core/auth/auth.service';
import { WorkService } from '../../core/work/work.service';
import { IconComponent } from '../../shared/components/icon.component';
import { Patient } from '../../shared/models/api.models';
import { PatientService } from '../reception/patient.service';

/** Names the patient a message or a task is about. Shown only to people who may open patients. */
@Component({
  changeDetection: ChangeDetectionStrategy.Eager,
  selector: 'selam-patient-picker',
  imports: [FormsModule, IconComponent],
  template: `
    @if (allowed) {
      @if (patientId(); as id) {
        <span class="inline-flex items-center gap-2 min-h-[34px] pl-3 pr-1 rounded-full bg-teal-soft text-teal-deep text-[12.5px] font-semibold">
          About {{ work.nameOf(id) }}
          <button type="button" (click)="patientId.set(null)" aria-label="Remove the patient" class="w-7 h-7 rounded-full inline-flex items-center justify-center hover:bg-white"><selam-icon name="close" [size]="13" /></button>
        </span>
      } @else if (!open()) {
        <button type="button" (click)="open.set(true)" class="min-h-[34px] px-2 -ml-2 rounded-control text-[12.5px] font-semibold text-brand-deep hover:bg-brand-soft">Add a patient</button>
      } @else {
        <div class="flex flex-col gap-1.5">
          <div class="flex gap-2">
            <input [(ngModel)]="term" [ngModelOptions]="{ standalone: true }" (keydown.enter)="$event.preventDefault(); find()" aria-label="Patient name, phone or MRN" placeholder="Patient name, phone or MRN"
                   autocomplete="off" class="flex-1 min-w-0 min-h-[38px] px-3 border border-line rounded-field text-[13px]" />
            <button type="button" (click)="find()" [disabled]="term.trim().length < 2" class="min-h-[38px] px-3 rounded-control border border-line bg-white text-[12.5px] font-semibold disabled:opacity-50">Find</button>
            <button type="button" (click)="reset()" class="min-h-[38px] px-2 text-[12.5px] font-semibold text-slate">Cancel</button>
          </div>
          @if (failed()) { <p role="alert" class="text-[12.5px] text-critical">Patients could not be searched. Try again.</p> }
          @if (found(); as list) {
            <ul class="max-h-44 overflow-y-auto border border-line rounded-field bg-white">
              @for (p of list; track p.id) {
                <li><button type="button" (click)="choose(p)" class="w-full text-left px-3 py-2 text-[13px] hover:bg-brand-soft"><span class="font-semibold">{{ p.fullName }}</span>
                  <span class="text-mute"> {{ mrn(p) }}{{ p.ageYears != null ? ' · ' + p.ageYears + ' y' : '' }}</span></button></li>
              } @empty { <li class="px-3 py-2 text-[13px] text-slate">No registered patient matches.</li> }
            </ul>
          }
        </div>
      }
    }
  `
})
export class PatientPickerComponent {
  private readonly patients = inject(PatientService);
  readonly work = inject(WorkService);
  readonly allowed = inject(AuthService).hasPermission('patient.read');

  readonly patientId = model<string | null>(null);
  readonly open = signal(false);
  readonly found = signal<Patient[] | null>(null);
  readonly failed = signal(false);
  term = '';

  find(): void {
    if (this.term.trim().length < 2) return;
    this.failed.set(false);
    this.patients.search(this.term.trim(), 0, 10).subscribe({
      next: (page) => this.found.set(page.items),
      error: () => { this.found.set(null); this.failed.set(true); }
    });
  }

  choose(p: Patient): void {
    this.work.lookUp([p.id]);
    this.patientId.set(p.id);
    this.reset();
  }

  reset(): void {
    this.open.set(false);
    this.found.set(null);
    this.failed.set(false);
    this.term = '';
  }

  mrn(p: Patient): string {
    return p.identifiers.find((i) => i.type === 'MRN')?.value ?? '';
  }
}
