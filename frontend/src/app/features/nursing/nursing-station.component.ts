import { CommonModule } from '@angular/common';
import { ChangeDetectionStrategy, Component, inject, OnInit, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { AppointmentService, refusal } from '../appointments/appointment.service';
import { Inpatient, RISK_TEXT, Risk } from './nursing.models';
import { NursingService } from './nursing.service';

/** Admitted patients at this facility, the highest early warning score first. */
@Component({
    changeDetection: ChangeDetectionStrategy.Eager,
    selector: 'selam-nursing-station',
    imports: [CommonModule, RouterLink],
    template: `
    <div class="flex flex-col gap-5 max-w-4xl">
      <h1 class="font-display text-2xl font-bold">Nursing station</h1>
      @if (error()) { <p role="alert" class="text-sm text-critical">{{ error() }}</p> }
      @if (patients().length === 0 && !error()) { <p class="text-sm text-slate">No patients are admitted here.</p> }
      <ul class="flex flex-col gap-2" aria-label="Inpatients">
        @for (p of patients(); track p.patientId) {
          <li class="bg-white border border-line rounded-card p-4 flex flex-wrap items-center gap-3 text-sm"
              [class.border-critical]="p.latestRisk === 'HIGH'" [attr.aria-label]="name(p.patientId)">
            <a [routerLink]="['/nursing/patients', p.patientId]" class="font-bold text-brand-deep underline">{{ name(p.patientId) }}</a>
            <span class="text-slate">admitted {{ p.since | date: 'd MMM' }}</span>
            @if (p.latestRisk) {
              <span class="font-bold" [class.text-critical]="p.latestRisk === 'HIGH' || p.latestRisk === 'MEDIUM'">
                Score {{ p.latestScore ?? '–' }} · {{ riskText(p.latestRisk) }}
              </span>
              <span class="text-slate">at {{ p.latestObservedAt | date: 'HH:mm, d MMM' }}</span>
            } @else {
              <span class="text-caution font-semibold">No observations this stay</span>
            }
            <span class="ml-auto text-slate">{{ p.activeMedicines }} active medicine{{ p.activeMedicines === 1 ? '' : 's' }}</span>
          </li>
        }
      </ul>
    </div>
  `
})
export class NursingStationComponent implements OnInit {
  private readonly nursing = inject(NursingService);
  private readonly patientsApi = inject(AppointmentService);
  readonly patients = signal<Inpatient[]>([]);
  readonly names = signal<Record<string, string>>({});
  readonly error = signal<string | null>(null);

  ngOnInit(): void {
    this.nursing.inpatients().subscribe({
      next: (list) => {
        this.patients.set(list);
        this.patientsApi.patients(list.map((p) => p.patientId)).subscribe({
          next: (m) => this.names.set(Object.fromEntries([...m].map(([id, p]) => [id, p.restricted ? 'Restricted patient' : (p.fullName ?? 'Patient')]))),
          error: () => undefined
        });
      },
      error: (e) => this.error.set(refusal(e))
    });
  }

  name(id: string): string {
    return this.names()[id] ?? 'Patient';
  }

  riskText(r: Risk): string {
    return RISK_TEXT[r];
  }
}
