import { CommonModule } from '@angular/common';
import { BreakGlassComponent } from '../access/break-glass.component';
import { CARE_RELATIONSHIP_REQUIRED } from '../access/care-access.service';
import { ChangeDetectionStrategy, Component, computed, inject, OnInit, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { AuthService } from '../../core/auth/auth.service';
import { FacilityDirectory } from '../../core/organization/facility-directory.service';
import { PatientSummary, TriageLevel, dayAndTime, words } from '../appointments/appointment.models';
import { AppointmentService, refusal } from '../appointments/appointment.service';
import { LabOrdersPanelComponent } from '../laboratory/lab-orders-panel.component';
import { ImagingPanelComponent } from '../radiology/imaging-panel.component';
import { PrescriptionsPanelComponent } from '../pharmacy/prescriptions-panel.component';
import { AdmissionRequestComponent } from '../admission/admission-request.component';
import { PlansPanelComponent } from '../plans/plans-panel.component';
import { FLAG_TEXT, VITAL_FIELDS, Vital, Vitals } from '../triage/triage.models';
import {
  CodingSystem, Diagnosis, DiagnosisRank, Encounter, EncounterSummary, Note, SECTIONS, Section
} from './consultation.models';
import { ConsultationService, refusalCode } from './consultation.service';

const LEVEL_STYLE: Record<TriageLevel, string> = {
  RED: 'bg-[#C0392B] text-white', ORANGE: 'bg-[#E67E22] text-white', YELLOW: 'bg-[#F4D03F] text-ink',
  GREEN: 'bg-[#27AE60] text-white', BLUE: 'bg-[#2E86C1] text-white'
};

interface SectionState {
  draft: string;
  /** The version this draft was started from; null if the section had not been written. */
  base: string | null;
  saving: boolean;
  message: string | null;
  error: string | null;
  /** Someone else's newer text, shown when a save was refused because the section changed. */
  theirs: Note | null;
}

/**
 * The consultation. Opened from the queue (which starts it, or reopens the one
 * already started for the ticket) or by its address. Each note section is
 * saved on its own as a new version. The doctor who opened it records the
 * diagnoses and signs; after that the record only takes addenda.
 */
@Component({
    changeDetection: ChangeDetectionStrategy.Eager,
    selector: 'selam-consultation',
    imports: [CommonModule, FormsModule, RouterLink, LabOrdersPanelComponent, ImagingPanelComponent, PrescriptionsPanelComponent, PlansPanelComponent, BreakGlassComponent, AdmissionRequestComponent],
    template: `
    <div class="flex flex-col gap-5 max-w-5xl">
      <div class="flex flex-wrap items-center gap-3">
        <h1 class="font-display text-2xl font-bold mr-auto">Consultation</h1>
        <a routerLink="/queue" class="text-sm font-semibold underline">Back to the queue</a>
      </div>

      @if (careBlocked(); as patientId) {
        <selam-break-glass [patientId]="patientId" (opened)="retry()" />
      } @else if (error()) {
        <p role="alert" class="text-sm text-critical bg-danger-soft border border-danger/30 rounded-field px-3 py-2">{{ error() }}</p>
      }

      @if (encounter(); as e) {
        <section class="bg-white border border-line rounded-card p-5 flex flex-wrap items-baseline gap-x-4 gap-y-1">
          @if (patient(); as p) {
            @if (p.restricted) { <span class="italic text-slate">Restricted record</span> }
            @else {
              <span class="text-lg font-bold">{{ p.fullName }}</span>
              <span class="text-sm text-slate">{{ p.medicalRecordNumber }} · {{ words(p.sex) }}{{ p.ageYears != null ? ' · ' + p.ageYears + ' years' : '' }}</span>
            }
          } @else { <span class="text-mute">Loading…</span> }
          <span class="text-sm ml-auto" data-testid="encounter-state">
            <span class="font-semibold">{{ statusText(e) }}</span>
            · {{ e.clinicianName || 'Doctor' }} · opened {{ when(e.startedAt) }}
          </span>
        </section>

        @if (e.status === 'CANCELLED') {
          <p role="status" class="text-sm bg-warning-soft border border-warning/40 rounded-field px-3 py-2">
            Cancelled {{ when(e.cancelledAt!) }}: {{ e.cancelReason }}. What was written is kept below.
          </p>
        }

        @if (e.triage; as t) {
          <section class="bg-white border border-line rounded-card p-4 flex flex-col gap-2 text-sm" aria-label="Triage">
            <div class="flex flex-wrap items-center gap-3">
              <span class="text-xs font-bold px-2 py-0.5 rounded-full" [class]="levelStyle(t.level)">{{ words(t.level) }}</span>
              <span class="font-semibold">{{ t.chiefComplaint }}</span>
              <span class="text-slate ml-auto">Triage {{ when(t.assessedAt) }}{{ t.assessedByName ? ' · ' + t.assessedByName : '' }}</span>
            </div>
            <ng-container *ngTemplateOutlet="vitalList; context: { $implicit: t.vitals }"></ng-container>
            @if (t.painScore != null) { <span>Pain {{ t.painScore }}/10</span> }
            @if (t.notes) { <p class="text-slate">{{ t.notes }}</p> }
          </section>
        }

        <!-- Note sections -->
        <section class="flex flex-col gap-4" aria-label="Note">
          @for (s of sections; track s.key) {
            @if (open(e) || current(e, s.key)) {
              <div class="bg-white border border-line rounded-card p-4 flex flex-col gap-2">
                <div class="flex flex-wrap items-baseline gap-2">
                  <h2 class="text-sm font-bold">{{ s.label }}</h2>
                  @if (current(e, s.key); as n) {
                    <span class="text-xs text-slate">Version {{ n.version }} · {{ n.authorName || 'Unknown' }} · {{ when(n.writtenAt) }}</span>
                  }
                </div>
                @if (open(e) && canDocument) {
                  <textarea [(ngModel)]="state[s.key].draft" [name]="'note-' + s.key" rows="4" maxlength="20000"
                            [attr.aria-label]="s.label" [placeholder]="s.hint"
                            class="px-3 py-2 border border-line rounded-field text-sm leading-relaxed"></textarea>
                  @if (state[s.key].theirs; as theirs) {
                    <div class="text-sm bg-warning-soft border border-warning/40 rounded-field px-3 py-2 flex flex-col gap-1">
                      <span class="font-semibold">{{ theirs.authorName || 'Someone' }} saved this section at {{ when(theirs.writtenAt) }}. Their text:</span>
                      <p class="whitespace-pre-wrap">{{ theirs.content }}</p>
                      <span class="text-xs">Your text is kept in the box. Merge what you need, then save again.</span>
                    </div>
                  }
                  <div class="flex flex-wrap items-center gap-3">
                    <button type="button" (click)="saveSection(s.key)"
                            [disabled]="state[s.key].saving || !dirty(e, s.key) || !state[s.key].draft.trim()"
                            class="min-h-[36px] px-4 rounded-control bg-brand text-white text-xs font-bold disabled:opacity-50">
                      Save {{ s.label.toLowerCase() }}
                    </button>
                    @if (dirty(e, s.key)) { <span class="text-xs text-caution">Not saved</span> }
                    @if (state[s.key].message) { <span role="status" class="text-xs text-brand-deep">{{ state[s.key].message }}</span> }
                    @if (state[s.key].error) { <span role="alert" class="text-xs text-critical">{{ state[s.key].error }}</span> }
                  </div>
                } @else {
                  <p class="text-sm whitespace-pre-wrap leading-relaxed">{{ current(e, s.key)?.content }}</p>
                }
              </div>
            }
          }
        </section>

        <!-- Vital signs taken in the room -->
        @if (e.vitals.length > 0 || (open(e) && canDocument)) {
          <section class="bg-white border border-line rounded-card p-4 flex flex-col gap-3" aria-label="Vital signs in the consultation">
            <h2 class="text-sm font-bold">Vital signs in the consultation</h2>
            <ng-container *ngTemplateOutlet="vitalList; context: { $implicit: e.vitals }"></ng-container>
            @if (open(e) && canDocument) {
              <div class="grid grid-cols-2 md:grid-cols-4 gap-3">
                @for (f of vitalFields; track f.key) {
                  <label class="flex flex-col gap-1">
                    <span class="text-xs text-slate">{{ f.label }} ({{ f.unit }})</span>
                    <input type="number" inputmode="decimal" [step]="f.step" [name]="'v-' + f.key"
                           [ngModel]="vitals[f.key]" (ngModelChange)="vitals[f.key] = $event"
                           class="min-h-[36px] px-3 border border-line rounded-field text-sm tabular-nums" />
                  </label>
                }
              </div>
              <div><button type="button" (click)="recordVitals()" [disabled]="busy()"
                      class="min-h-[36px] px-4 rounded-control border border-line text-xs font-bold disabled:opacity-50">Record vital signs</button></div>
            }
          </section>
        }

        <!-- Diagnoses -->
        <section class="bg-white border border-line rounded-card p-4 flex flex-col gap-3" aria-label="Diagnoses">
          <h2 class="text-sm font-bold">Diagnoses</h2>
          @if (e.diagnoses.length === 0) { <p class="text-sm text-slate">None recorded.</p> }
          <ul class="flex flex-col gap-1.5 text-sm">
            @for (d of e.diagnoses; track d.id) {
              <li class="flex flex-wrap items-center gap-2" [class.text-mute]="d.withdrawnAt">
                <span class="text-xs font-bold px-2 py-0.5 rounded-full border border-line">{{ d.rank === 'PRIMARY' ? 'Primary' : 'Secondary' }}</span>
                <span [class.line-through]="d.withdrawnAt"><span class="font-mono font-semibold">{{ d.code }}</span> {{ d.name }}</span>
                <span class="text-xs text-slate">{{ d.codingSystem }}{{ d.withdrawnAt ? ' · withdrawn' : '' }}</span>
                @if (!d.withdrawnAt && open(e) && canSign) {
                  <button type="button" (click)="withdraw(d)" [disabled]="busy()" [attr.aria-label]="'Withdraw ' + d.code"
                          class="ml-auto min-h-[30px] px-3 rounded-field border border-line text-xs font-semibold disabled:opacity-50">Withdraw</button>
                }
              </li>
            }
          </ul>
          @if (open(e) && canSign) {
            <form (ngSubmit)="addDiagnosis()" class="flex flex-wrap items-end gap-3">
              <label class="flex flex-col gap-1">
                <span class="text-xs text-slate">Coding system</span>
                <select [(ngModel)]="dx.codingSystem" name="dxSystem" class="min-h-[36px] px-2 border border-line rounded-field text-sm bg-white">
                  <option value="ICD-11">ICD-11</option>
                  <option value="ICD-10">ICD-10</option>
                </select>
              </label>
              <label class="flex flex-col gap-1">
                <span class="text-xs text-slate">Code</span>
                <input [(ngModel)]="dx.code" name="dxCode" maxlength="20" class="min-h-[36px] w-28 px-3 border border-line rounded-field text-sm font-mono" />
              </label>
              <label class="flex flex-col gap-1 grow">
                <span class="text-xs text-slate">Diagnosis</span>
                <input [(ngModel)]="dx.name" name="dxName" maxlength="255" class="min-h-[36px] px-3 border border-line rounded-field text-sm" />
              </label>
              <label class="flex flex-col gap-1">
                <span class="text-xs text-slate">Rank</span>
                <select [(ngModel)]="dx.rank" name="dxRank" class="min-h-[36px] px-2 border border-line rounded-field text-sm bg-white">
                  <option value="PRIMARY">Primary</option>
                  <option value="SECONDARY">Secondary</option>
                </select>
              </label>
              <button type="submit" [disabled]="busy() || !dx.code.trim() || !dx.name.trim()"
                      class="min-h-[36px] px-4 rounded-control border border-line text-xs font-bold disabled:opacity-50">Add diagnosis</button>
            </form>
            <p class="text-xs text-slate">Codes are checked for their shape only. Look the code up in the coding system your facility uses.</p>
          }
        </section>

        <selam-lab-orders [encounterId]="e.id" [open]="open(e)" [zone]="zone()" />
        <selam-imaging-orders [encounterId]="e.id" [open]="open(e)" [zone]="zone()" />
        <selam-prescriptions [encounterId]="e.id" [open]="open(e)" [zone]="zone()" />
        <selam-treatment-plans [patientId]="e.patientId" [encounterId]="e.id" />
        @if (canAskAdmission) { <selam-admission-request [patientId]="e.patientId" [encounterId]="e.id" [open]="open(e)" /> }

        <!-- Signing and cancelling -->
        @if (open(e) && canSign) {
          @if (isMine(e)) {
            <section class="bg-white border border-line rounded-card p-4 flex flex-col gap-3" aria-label="Sign">
              <h2 class="text-sm font-bold">Sign</h2>
              <p class="text-sm text-slate">Once signed, the consultation cannot be changed. Later findings go in an addendum.</p>
              @if (unsaved(e).length > 0) {
                <p class="text-sm text-caution">Save or clear your changes to {{ unsaved(e).join(', ') }} first.</p>
              }
              <label class="flex items-center gap-2 text-sm">
                <input type="checkbox" [(ngModel)]="confirmSign" name="confirmSign" />
                I have reviewed this consultation and it is complete and correct.
              </label>
              <div class="flex flex-wrap gap-3">
                <button type="button" (click)="sign()" [disabled]="busy() || !confirmSign || unsaved(e).length > 0"
                        class="min-h-[40px] px-5 rounded-control bg-brand text-white text-sm font-bold disabled:opacity-50">Sign consultation</button>
              </div>
              <details class="text-sm">
                <summary class="cursor-pointer text-slate">Cancel this consultation</summary>
                <div class="flex flex-wrap items-end gap-3 mt-2">
                  <label class="flex flex-col gap-1 grow">
                    <span class="text-xs text-slate">Reason (kept on the record)</span>
                    <input [(ngModel)]="cancelReason" name="cancelReason" maxlength="500" class="min-h-[36px] px-3 border border-line rounded-field text-sm" />
                  </label>
                  <button type="button" (click)="cancel()" [disabled]="busy() || !cancelReason.trim()"
                          class="min-h-[36px] px-4 rounded-control border border-critical text-critical text-xs font-bold disabled:opacity-50">Cancel consultation</button>
                </div>
              </details>
            </section>
          } @else {
            <p class="text-sm text-slate">{{ e.clinicianName || 'The doctor who opened it' }} signs this consultation.</p>
          }
        }

        <!-- Addenda -->
        @if (e.status === 'SIGNED') {
          <section class="bg-white border border-line rounded-card p-4 flex flex-col gap-3" aria-label="Addenda">
            <h2 class="text-sm font-bold">Addenda</h2>
            @for (a of e.addenda; track a.id) {
              <div class="text-sm border-l-4 border-line pl-3">
                <span class="text-xs text-slate">{{ a.authorName || 'Unknown' }} · {{ when(a.writtenAt) }}</span>
                <p class="whitespace-pre-wrap">{{ a.content }}</p>
              </div>
            } @empty { <p class="text-sm text-slate">None.</p> }
            @if (canSign) {
              <label class="flex flex-col gap-1">
                <span class="text-xs text-slate">Add an addendum</span>
                <textarea [(ngModel)]="addendumText" name="addendum" rows="3" maxlength="20000"
                          class="px-3 py-2 border border-line rounded-field text-sm"></textarea>
              </label>
              <div><button type="button" (click)="addAddendum()" [disabled]="busy() || !addendumText.trim()"
                      class="min-h-[36px] px-4 rounded-control bg-brand text-white text-xs font-bold disabled:opacity-50">Add addendum</button></div>
            }
          </section>
        }

      } @else if (!error()) {
        <p class="text-sm text-slate">Opening the consultation…</p>
      }

      @if (otherConsultations().length > 0) {
        <section class="flex flex-col gap-2" aria-label="Earlier consultations">
          <h2 class="text-sm font-bold">{{ encounter() ? 'Other consultations here' : 'Consultations here' }}</h2>
          <ul class="bg-white border border-line rounded-card divide-y divide-line text-sm">
            @for (c of otherConsultations(); track c.id) {
              <li class="px-4 py-2 flex flex-wrap gap-3">
                <a [routerLink]="['/consultation', c.id]" class="font-semibold underline">{{ when(c.startedAt) }}</a>
                <span>{{ words(c.status) }}</span>
                <span class="text-slate">{{ c.clinicianName }}</span>
                <span class="ml-auto">{{ c.primaryDiagnosis || 'No primary diagnosis' }}</span>
              </li>
            }
          </ul>
        </section>
      }
    </div>

    <ng-template #vitalList let-vitals>
      @if (vitals.length > 0) {
        <ul class="flex flex-wrap gap-x-5 gap-y-1 tabular-nums text-sm">
          @for (v of vitals; track $index) {
            <li [class.font-bold]="v.flag" [class.text-critical]="v.flag === 'LL' || v.flag === 'HH'">
              {{ vitalLabel(v) }} {{ v.value }} {{ v.unit }}{{ v.flag ? ' (' + flagText(v) + ')' : '' }}
            </li>
          }
        </ul>
      }
    </ng-template>
  `
})
export class ConsultationComponent implements OnInit {
  private readonly api = inject(ConsultationService);
  private readonly appointments = inject(AppointmentService);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly auth = inject(AuthService);
  private readonly directory = inject(FacilityDirectory);

  readonly sections = SECTIONS;
  readonly vitalFields = VITAL_FIELDS;
  readonly words = words;
  readonly canSign = this.auth.hasPermission('encounter.sign');
  readonly canDocument = this.auth.hasPermission('encounter.document');
  readonly canAskAdmission = this.auth.hasPermission('admission.request');

  readonly encounter = signal<Encounter | null>(null);
  readonly patient = signal<PatientSummary | null>(null);
  readonly consultations = signal<EncounterSummary[]>([]);
  readonly busy = signal(false);
  readonly error = signal<string | null>(null);
  readonly otherConsultations = computed(() => this.consultations().filter((c) => c.id !== this.encounter()?.id));
  readonly zone = computed(() => {
    const id = this.auth.facilityId();
    return id ? this.directory.byId().get(id)?.timeZone : undefined;
  });

  readonly state = Object.fromEntries(SECTIONS.map((s) => [s.key, blank()])) as Record<Section, SectionState>;
  dx: { codingSystem: CodingSystem; code: string; name: string; rank: DiagnosisRank } =
    { codingSystem: 'ICD-11', code: '', name: '', rank: 'PRIMARY' };
  vitals: Vitals = {};
  confirmSign = false;
  private patientRequested: string | null = null;
  cancelReason = '';
  addendumText = '';

  /** The patient whose record needs emergency access before this screen can open it. */
  readonly careBlocked = signal<string | null>(null);

  /** After an emergency opening, the screen loads again; the banner stays until it closes. */
  retry(): void {
    this.error.set(null);
    this.ngOnInit();
  }

  ngOnInit(): void {
    const id = this.route.snapshot.paramMap.get('encounterId');
    const q = this.route.snapshot.queryParamMap;
    if (id) {
      this.api.get(id).subscribe({ next: (e) => this.arrive(e), error: (err) => this.error.set(refusal(err)) });
    } else if (q.get('patient')) {
      // Opening from the queue: start it, or get the one already open for this ticket, then give it its own address.
      this.api.start({ patientId: q.get('patient')!, ticketId: q.get('ticket') ?? undefined, appointmentId: q.get('appointment') ?? undefined })
        .subscribe({
          next: (e) => { this.arrive(e); void this.router.navigate(['/consultation', e.id], { replaceUrl: true }); },
          error: (err) => {
            if (refusalCode(err) === CARE_RELATIONSHIP_REQUIRED) {
              this.careBlocked.set(q.get('patient'));
              return;
            }
            this.error.set(refusalCode(err) === 'ENCOUNTER_OPEN' ? refusal(err) + ' It is listed below.' : refusal(err));
          }
        });
      this.loadPatient(q.get('patient')!);
      this.loadConsultations(q.get('patient')!);
    } else {
      this.error.set('Open a consultation from a ticket on the queue.');
    }
  }

  open(e: Encounter): boolean { return e.status === 'IN_PROGRESS'; }
  isMine(e: Encounter): boolean { return e.clinicianId === this.auth.currentUser()?.userId; }
  current(e: Encounter, section: Section): Note | undefined { return e.notes.find((n) => n.section === section); }
  dirty(e: Encounter, section: Section): boolean { return this.state[section].draft.trim() !== (this.current(e, section)?.content ?? ''); }
  unsaved(e: Encounter): string[] {
    return SECTIONS.filter((s) => this.dirty(e, s.key)).map((s) => s.label.toLowerCase());
  }
  statusText(e: Encounter): string {
    if (e.status === 'SIGNED') return `Signed ${this.when(e.signedAt!)}${e.signedByName ? ' by ' + e.signedByName : ''}`;
    return e.status === 'CANCELLED' ? 'Cancelled' : 'Open';
  }
  when(instant: string): string { return dayAndTime(instant, this.zone()); }
  levelStyle(l: TriageLevel): string { return LEVEL_STYLE[l]; }
  vitalLabel(v: Vital): string { return VITAL_FIELDS.find((f) => f.kind === v.kind)?.label ?? words(v.kind); }
  flagText(v: Vital): string { return v.flag ? FLAG_TEXT[v.flag] : ''; }

  saveSection(section: Section): void {
    const e = this.encounter();
    if (!e) return;
    const s = this.state[section];
    s.saving = true;
    s.message = null;
    s.error = null;
    this.api.saveNote(e.id, section, s.draft.trim(), s.base).subscribe({
      next: (updated) => {
        s.saving = false;
        s.theirs = null;
        this.refresh(updated, section);
        s.message = `Saved, version ${this.current(updated, section)?.version ?? 1}`;
      },
      error: (err) => {
        s.saving = false;
        s.error = refusal(err);
        if (refusalCode(err) === 'NOTE_CHANGED') {
          // Keep this writer's text; show the other version and let the next save replace it knowingly.
          this.api.get(e.id).subscribe((latest) => {
            this.encounter.set(latest);
            const theirs = this.current(latest, section) ?? null;
            s.theirs = theirs;
            s.base = theirs?.id ?? null;
          });
        }
      }
    });
  }

  recordVitals(): void {
    const e = this.encounter();
    if (!e) return;
    const vitals: Vitals = {};
    for (const f of VITAL_FIELDS) {
      const value = this.vitals[f.key];
      if (value !== null && value !== undefined && `${value}` !== '') vitals[f.key] = Number(value);
    }
    this.run(this.api.vitals(e.id, vitals), () => { this.vitals = {}; });
  }

  addDiagnosis(): void {
    const e = this.encounter();
    if (!e) return;
    this.run(this.api.addDiagnosis(e.id, { ...this.dx, code: this.dx.code.trim(), name: this.dx.name.trim() }), () => {
      this.dx = { codingSystem: this.dx.codingSystem, code: '', name: '', rank: 'SECONDARY' };
    });
  }

  withdraw(d: Diagnosis): void {
    const e = this.encounter();
    if (e) this.run(this.api.withdrawDiagnosis(e.id, d.id));
  }

  sign(): void {
    const e = this.encounter();
    if (e && this.confirmSign) this.run(this.api.sign(e.id), () => { this.confirmSign = false; this.loadConsultations(e.patientId); });
  }

  cancel(): void {
    const e = this.encounter();
    if (e) this.run(this.api.cancel(e.id, this.cancelReason.trim()), () => { this.cancelReason = ''; this.loadConsultations(e.patientId); });
  }

  addAddendum(): void {
    const e = this.encounter();
    if (e) this.run(this.api.addendum(e.id, this.addendumText.trim()), () => { this.addendumText = ''; });
  }

  private run(request: ReturnType<ConsultationService['get']>, after?: () => void): void {
    this.busy.set(true);
    this.error.set(null);
    request.subscribe({
      next: (updated) => { this.busy.set(false); this.refresh(updated); after?.(); },
      error: (err) => { this.busy.set(false); this.error.set(refusal(err)); }
    });
  }

  private arrive(e: Encounter): void {
    this.refresh(e);
    if (this.patientRequested !== e.patientId) {
      this.loadPatient(e.patientId);
      this.loadConsultations(e.patientId);
    }
  }

  /**
   * Takes the service's answer. Sections being edited keep the writer's text;
   * the others, and the one just saved, show what is stored.
   */
  private refresh(e: Encounter, saved?: Section): void {
    const before = this.encounter();
    for (const s of SECTIONS) {
      const st = this.state[s.key];
      const stored = this.current(e, s.key);
      const editing = before && s.key !== saved && this.dirty(before, s.key);
      if (!editing) {
        st.draft = stored?.content ?? '';
        st.base = stored?.id ?? null;
      }
    }
    this.encounter.set(e);
  }

  private loadPatient(id: string): void {
    this.patientRequested = id;
    this.appointments.patients([id]).subscribe({ next: (m) => this.patient.set(m.get(id) ?? null), error: () => undefined });
  }

  private loadConsultations(patientId: string): void {
    this.api.ofPatient(patientId).subscribe({ next: (list) => this.consultations.set(list), error: () => undefined });
  }
}

function blank(): SectionState {
  return { draft: '', base: null, saving: false, message: null, error: null, theirs: null };
}
