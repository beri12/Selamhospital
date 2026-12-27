import { CommonModule } from '@angular/common';
import { ChangeDetectionStrategy, Component, computed, inject, OnInit, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { AuthService } from '../../core/auth/auth.service';
import { FacilityDirectory } from '../../core/organization/facility-directory.service';
import { PatientSummary, TRIAGE_LEVELS, TriageLevel, dayAndTime, words } from '../appointments/appointment.models';
import { AppointmentService, refusal } from '../appointments/appointment.service';
import { FLAG_TEXT, TriageAssessment, VITAL_FIELDS, Vital, Vitals } from './triage.models';
import { TriageService } from './triage.service';

const LEVEL_STYLE: Record<TriageLevel, string> = {
  RED: 'bg-[#C0392B] text-white border-[#C0392B]',
  ORANGE: 'bg-[#E67E22] text-white border-[#E67E22]',
  YELLOW: 'bg-[#F4D03F] text-ink border-[#D4B12F]',
  GREEN: 'bg-[#27AE60] text-white border-[#27AE60]',
  BLUE: 'bg-[#2E86C1] text-white border-[#2E86C1]'
};

/**
 * The triage form. The nurse records the complaint and the vital signs and
 * chooses the level; nothing here chooses it for them. Values outside adult
 * reference bands are marked after saving, as a reading aid. Saving sends the
 * level to the queue, which reorders itself.
 */
@Component({
    changeDetection: ChangeDetectionStrategy.Eager,
    selector: 'selam-triage',
    imports: [CommonModule, FormsModule, RouterLink],
    template: `
    <div class="flex flex-col gap-5 max-w-5xl">
      <div class="flex flex-wrap items-center gap-3">
        <h1 class="font-display text-2xl font-bold mr-auto">Triage</h1>
        <a routerLink="/queue" class="text-sm font-semibold underline">Back to the queue</a>
      </div>

      @if (!patientId) {
        <p class="text-sm text-slate">Open triage from a ticket on the queue.</p>
      } @else {
        <section class="bg-white border border-line rounded-card p-5 flex flex-wrap items-baseline gap-x-4 gap-y-1">
          @if (patient(); as p) {
            @if (p.restricted) {
              <span class="italic text-slate">Restricted record</span>
            } @else {
              <span class="text-lg font-bold" data-testid="triage-patient">{{ p.fullName }}</span>
              <span class="text-sm text-slate">{{ p.medicalRecordNumber }} · {{ words(p.sex) }}{{ p.ageYears != null ? ' · ' + p.ageYears + ' years' : ' · age not recorded' }}</span>
            }
          } @else { <span class="text-mute">Loading…</span> }
          @if (ticketNumber) { <span class="text-sm font-semibold ml-auto">Ticket {{ ticketNumber }}</span> }
        </section>

        @if (error()) {
          <p role="alert" class="text-sm text-critical bg-danger-soft border border-danger/30 rounded-field px-3 py-2">{{ error() }}</p>
        }

        @if (saved(); as s) {
          <section role="status" class="bg-white border border-line rounded-card p-5 flex flex-col gap-3">
            <h2 class="text-base font-bold">Recorded: {{ words(s.level) }}</h2>
            <p class="text-sm text-slate">The queue moves this patient to their level within a few seconds.</p>
            <ng-container *ngTemplateOutlet="assessment; context: { $implicit: s }"></ng-container>
            <div class="flex gap-3">
              <a routerLink="/queue" class="min-h-[40px] px-4 inline-flex items-center rounded-control bg-brand text-white text-sm font-bold">Back to the queue</a>
              <button type="button" (click)="again()" class="min-h-[40px] px-4 rounded-control border border-line text-sm font-semibold">Reassess</button>
            </div>
          </section>
        } @else {
          <form (ngSubmit)="save()" class="bg-white border border-line rounded-card p-5 flex flex-col gap-5">
            <label class="flex flex-col gap-1.5">
              <span class="text-xs font-semibold text-slate">Chief complaint</span>
              <input [(ngModel)]="complaint" name="complaint" maxlength="500" required
                     class="min-h-[40px] px-3 border border-line rounded-field text-sm" />
            </label>

            <fieldset class="flex flex-col gap-2">
              <legend class="text-xs font-semibold text-slate mb-1.5">Vital signs (leave blank what was not measured)</legend>
              <div class="grid grid-cols-2 md:grid-cols-4 gap-3">
                @for (f of fields; track f.key) {
                  <label class="flex flex-col gap-1.5">
                    <span class="text-xs text-slate">{{ f.label }} ({{ f.unit }})</span>
                    <input type="number" inputmode="decimal" [step]="f.step" [name]="f.key"
                           [ngModel]="vitals[f.key]" (ngModelChange)="vitals[f.key] = $event"
                           class="min-h-[40px] px-3 border border-line rounded-field text-sm tabular-nums" />
                  </label>
                }
              </div>
            </fieldset>

            <div class="flex flex-wrap gap-5 items-end">
              <label class="flex flex-col gap-1.5">
                <span class="text-xs font-semibold text-slate">Pain (0 to 10)</span>
                <input type="number" min="0" max="10" step="1" [(ngModel)]="pain" name="pain"
                       class="min-h-[40px] px-3 border border-line rounded-field text-sm w-24" />
              </label>
              <fieldset class="flex flex-col gap-1.5">
                <legend class="text-xs font-semibold text-slate mb-1.5">Triage level: your decision</legend>
                <div class="flex flex-wrap gap-2" role="radiogroup">
                  @for (l of levels; track l) {
                    <label class="min-h-[40px] px-4 inline-flex items-center gap-2 rounded-field border-2 text-sm font-bold cursor-pointer"
                           [class]="level === l ? levelStyle(l) : 'bg-white border-line'">
                      <input type="radio" name="level" [value]="l" [(ngModel)]="level" class="sr-only" />
                      {{ words(l) }}
                    </label>
                  }
                </div>
              </fieldset>
            </div>

            <label class="flex flex-col gap-1.5">
              <span class="text-xs font-semibold text-slate">Notes (optional)</span>
              <textarea [(ngModel)]="notes" name="notes" maxlength="2000" rows="3"
                        class="px-3 py-2 border border-line rounded-field text-sm"></textarea>
            </label>

            <div class="flex justify-end">
              <button type="submit" [disabled]="busy() || !complaint.trim() || !level"
                      class="min-h-[40px] px-5 rounded-control bg-brand text-white text-sm font-bold disabled:opacity-60">
                Record triage
              </button>
            </div>
          </form>
        }

        @if (history().length > 0) {
          <section class="flex flex-col gap-3">
            <h2 class="text-base font-bold">Earlier assessments here</h2>
            @for (h of history(); track h.id) {
              <div class="bg-white border border-line rounded-card p-4">
                <ng-container *ngTemplateOutlet="assessment; context: { $implicit: h }"></ng-container>
              </div>
            }
          </section>
        }
      }
    </div>

    <ng-template #assessment let-a>
      <div class="flex flex-col gap-2 text-sm">
        <div class="flex flex-wrap items-center gap-3">
          <span class="text-xs font-bold px-2 py-0.5 rounded-full border" [class]="levelStyle(a.level)">{{ words(a.level) }}</span>
          <span class="font-semibold">{{ a.chiefComplaint }}</span>
          <span class="text-slate ml-auto">{{ when(a.assessedAt) }}{{ a.assessedByName ? ' · ' + a.assessedByName : '' }}</span>
        </div>
        @if (a.vitals.length > 0) {
          <ul class="flex flex-wrap gap-x-5 gap-y-1 tabular-nums">
            @for (v of a.vitals; track v.kind) {
              <li [class.font-bold]="v.flag" [class.text-critical]="v.flag === 'LL' || v.flag === 'HH'">
                {{ label(v) }} {{ v.value }} {{ v.unit }}{{ v.flag ? ' (' + flagText(v) + ')' : '' }}
              </li>
            }
          </ul>
          <p class="text-xs text-slate">
            @if (a.adultBands) { Marked against adult reference bands, as a reading aid. }
            @else { Not marked: adult reference bands are not applied to patients under 18 or of unknown age. }
          </p>
        }
        @if (a.painScore != null) { <span>Pain {{ a.painScore }}/10</span> }
        @if (a.notes) { <p class="text-slate">{{ a.notes }}</p> }
      </div>
    </ng-template>
  `
})
export class TriageComponent implements OnInit {
  private readonly api = inject(TriageService);
  private readonly appointments = inject(AppointmentService);
  private readonly route = inject(ActivatedRoute);
  private readonly auth = inject(AuthService);
  private readonly directory = inject(FacilityDirectory);

  readonly fields = VITAL_FIELDS;
  readonly levels = TRIAGE_LEVELS;
  readonly words = words;

  readonly patientId = this.route.snapshot.queryParamMap.get('patient');
  readonly ticketId = this.route.snapshot.queryParamMap.get('ticket') ?? undefined;
  readonly ticketNumber = this.route.snapshot.queryParamMap.get('number');
  readonly appointmentId = this.route.snapshot.queryParamMap.get('appointment') ?? undefined;

  readonly patient = signal<PatientSummary | null>(null);
  readonly history = signal<TriageAssessment[]>([]);
  readonly saved = signal<TriageAssessment | null>(null);
  readonly busy = signal(false);
  readonly error = signal<string | null>(null);
  private readonly zone = computed(() => {
    const id = this.auth.facilityId();
    return id ? this.directory.byId().get(id)?.timeZone : undefined;
  });

  complaint = '';
  vitals: Vitals = {};
  pain: number | null = null;
  level: TriageLevel | null = null;
  notes = '';

  ngOnInit(): void {
    if (!this.patientId) return;
    this.appointments.patients([this.patientId]).subscribe({
      next: (m) => this.patient.set(m.get(this.patientId!) ?? null),
      error: () => this.error.set('The patient\'s details could not be loaded.')
    });
    this.loadHistory();
  }

  levelStyle(l: TriageLevel): string { return LEVEL_STYLE[l]; }
  when(instant: string): string { return dayAndTime(instant, this.zone()); }
  label(v: Vital): string { return VITAL_FIELDS.find((f) => f.kind === v.kind)?.label ?? words(v.kind); }
  flagText(v: Vital): string { return v.flag ? FLAG_TEXT[v.flag] : ''; }

  save(): void {
    if (!this.patientId || !this.level) return;
    const vitals: Vitals = {};
    for (const f of VITAL_FIELDS) {
      const value = this.vitals[f.key];
      if (value !== null && value !== undefined && `${value}` !== '') vitals[f.key] = Number(value);
    }
    this.busy.set(true);
    this.error.set(null);
    this.api.record({
      patientId: this.patientId,
      ticketId: this.ticketId,
      appointmentId: this.appointmentId,
      chiefComplaint: this.complaint.trim(),
      level: this.level,
      painScore: this.pain === null || `${this.pain}` === '' ? undefined : Number(this.pain),
      notes: this.notes.trim() || undefined,
      vitals
    }).subscribe({
      next: (a) => { this.busy.set(false); this.saved.set(a); this.loadHistory(); },
      error: (e) => { this.busy.set(false); this.error.set(refusal(e)); }
    });
  }

  again(): void {
    const last = this.saved();
    this.saved.set(null);
    this.complaint = last?.chiefComplaint ?? '';
    this.vitals = {};
    this.pain = null;
    this.level = null;
    this.notes = '';
  }

  private loadHistory(): void {
    this.api.ofPatient(this.patientId!).subscribe({
      next: (list) => this.history.set(list.filter((h) => h.id !== this.saved()?.id)),
      error: (e) => this.error.set(refusal(e))
    });
  }
}
