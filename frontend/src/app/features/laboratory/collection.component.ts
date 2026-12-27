import { CommonModule } from '@angular/common';
import {
  ChangeDetectionStrategy, Component, DestroyRef, ElementRef, Injector, OnInit, afterNextRender, computed, inject, signal, viewChild
} from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Observable } from 'rxjs';
import { AuthService } from '../../core/auth/auth.service';
import { FacilityDirectory } from '../../core/organization/facility-directory.service';
import { LABEL_PAGE_CSS, printOnly } from '../../shared/barcode/print-card';
import { PatientSummary, dayAndTime } from '../appointments/appointment.models';
import { AppointmentService, refusal } from '../appointments/appointment.service';
import { PatientCardService } from '../patients/patient-card.service';
import {
  CollectedSpecimen, ConfirmedBy, PRIORITY_NAME, PRIORITY_STYLE, PROBLEM_TEXT, ProblemReason, TubeLabel, WaitingSpecimen
} from './laboratory.models';
import { LaboratoryService } from './laboratory.service';
import { SpecimenLabelComponent } from './specimen-label.component';

interface Round { patientId: string; rows: WaitingSpecimen[] }

/**
 * Taking specimens, patient by patient: what to take and in which tube, the
 * check of who the patient is, the labels, and why a specimen could not be
 * taken. The service compares the card and the date of birth with the record,
 * so this screen never shows the date of birth beside the field that asks for it.
 */
@Component({
    changeDetection: ChangeDetectionStrategy.OnPush,
    selector: 'selam-collection',
    imports: [CommonModule, FormsModule, SpecimenLabelComponent],
    template: `
    <div class="flex flex-col gap-5">
      @if (error()) {
        <p role="alert" class="text-sm text-critical bg-danger-soft border border-danger/30 rounded-field px-3 py-2">{{ error() }}</p>
      }

      <div class="flex flex-wrap items-center gap-2">
        <form (ngSubmit)="find()" class="flex items-center gap-2">
          <label class="flex items-center min-h-[44px] px-3.5 border border-line rounded-control bg-white min-w-[260px]">
            <span class="sr-only">Find a patient by card</span>
            <input name="findCard" [(ngModel)]="findCard" placeholder="Scan a card to find the patient" autocomplete="off"
                   class="flex-1 min-w-0 bg-transparent text-sm outline-none" />
          </label>
          <button type="submit" [disabled]="busy() || !findCard.trim()"
                  class="min-h-[44px] px-4 rounded-control border border-line text-sm font-bold disabled:opacity-50">Find</button>
        </form>
        <div class="flex flex-wrap gap-2" role="group" aria-label="Specimen">
          @for (s of specimens(); track s.name) {
            <button type="button" [attr.aria-pressed]="specimen() === s.name" (click)="specimen.set(specimen() === s.name ? null : s.name)"
                    class="min-h-[36px] px-3 rounded-full text-xs font-semibold border"
                    [class]="specimen() === s.name ? 'bg-brand-soft text-brand-deep border-brand' : 'bg-white text-slate border-line'">
              {{ s.name }} {{ s.count }}
            </button>
          }
        </div>
        <button type="button" (click)="load()" [disabled]="loading()" class="min-h-[36px] px-2 text-sm font-semibold underline disabled:opacity-50">Refresh</button>
      </div>

      <div class="flex flex-wrap gap-5 items-start">
        <section class="flex-[1_1_380px] min-w-0 bg-white border border-line rounded-card" aria-label="Patients waiting">
          <h2 class="text-sm font-bold px-4 pt-4 pb-2">Waiting · {{ rounds().length }} {{ rounds().length === 1 ? 'patient' : 'patients' }}</h2>
          <ul>
            @for (r of rounds(); track r.patientId) {
              <li class="border-t border-line">
                <button type="button" (click)="choose(r.patientId)" [attr.aria-pressed]="chosen() === r.patientId"
                        class="w-full text-left px-4 py-3 flex flex-col gap-0.5" [class.bg-brand-soft]="chosen() === r.patientId">
                  <span class="flex flex-wrap items-center gap-2">
                    <span class="font-semibold text-sm">{{ name(r.patientId) }}</span>
                    @if (r.rows[0].priority !== 'ROUTINE') {
                      <span class="px-2 py-0.5 rounded-full text-xs font-bold" [class]="priorityStyle[r.rows[0].priority]">{{ priorityName[r.rows[0].priority] }}</span>
                    }
                  </span>
                  <span class="text-xs text-mute tabular-nums">{{ patients().get(r.patientId)?.medicalRecordNumber }}</span>
                  <span class="text-xs text-slate">{{ testsOf(r) }}</span>
                  <span class="text-xs text-slate">Ordered {{ when(r.rows[0].orderedAt) }}</span>
                  @if (again(r)) { <span class="text-xs font-bold text-critical">Collect again: a specimen was rejected</span> }
                </button>
              </li>
            } @empty {
              <li class="px-5 py-10 text-center text-sm text-slate border-t border-line">{{ loading() ? 'Loading…' : 'No specimen is waiting to be collected.' }}</li>
            }
          </ul>
        </section>

        @if (labelling().length) {
          <section class="flex-[1_1_440px] min-w-0 bg-white border border-line rounded-card p-5 flex flex-col gap-4" aria-label="Labels">
            <h2 class="text-lg font-bold">Label the tubes now</h2>
            <p class="text-sm text-slate">Stay with {{ name(labelling()[0].patientId) }} until every tube has its label.</p>
            <ul class="flex flex-col gap-1.5 text-sm" aria-label="Collected specimens">
              @for (c of labelling(); track c.sampleId) {
                <li><span class="font-mono font-semibold">{{ c.barcode }}</span> · {{ c.testName }} · {{ c.specimenType }}</li>
              }
            </ul>
            <div class="flex flex-wrap gap-2">
              @if (!printed()) {
                <button type="button" (click)="print(labelling())" [disabled]="busy()"
                        class="min-h-[40px] px-4 rounded-control bg-brand text-white text-sm font-bold disabled:opacity-50">
                  Print {{ labelling().length === 1 ? 'the label' : labelling().length + ' labels' }}
                </button>
              } @else {
                <p role="status" class="text-sm">Sent to the printer. If a label did not come out, print it again from the list below.</p>
              }
              <button type="button" (click)="labelling.set([])" class="min-h-[40px] px-4 rounded-control border border-line text-sm font-bold">Tubes are labelled</button>
            </div>
          </section>
        } @else if (round(); as r) {
          <section class="flex-[1_1_440px] min-w-0 bg-white border border-line rounded-card p-5 flex flex-col gap-4" aria-label="Collect">
            <h2 class="text-lg font-bold">{{ name(r.patientId) }}</h2>

            <fieldset class="flex flex-col gap-3">
              <legend class="text-sm font-bold mb-2">1. What to take</legend>
              @for (w of r.rows; track w.id) {
                <label class="flex items-start gap-2.5 text-sm border border-line rounded-field p-3">
                  <input type="checkbox" class="mt-1" [name]="'take-' + w.id" [checked]="taking().has(w.id)" (change)="toggle(w.id)" />
                  <span class="flex flex-col gap-0.5 min-w-0">
                    <span><span class="font-semibold">{{ w.testName }}</span>&ngsp;<span class="text-slate">· {{ w.specimenType }}</span>
                      @if (w.priority !== 'ROUTINE') { <span class="ml-1 text-xs font-bold">{{ priorityName[w.priority] }}</span> }</span>
                    @if (w.container) { <span class="font-semibold text-brand-deep">{{ w.container }}</span> }
                    @if (w.collectionInstructions) { <span>{{ w.collectionInstructions }}</span> }
                    @if (w.clinicalIndication) { <span class="text-xs text-slate">For: {{ w.clinicalIndication }}</span> }
                    @if (w.instructions) { <span class="text-xs text-slate">Doctor's note: {{ w.instructions }}</span> }
                    @if (w.rejectionReason) { <span class="text-xs font-bold text-critical">The last specimen was rejected {{ when(w.rejectedAt) }}: {{ w.rejectionReason }}</span> }
                    @if (w.problem; as p) {
                      <span class="text-xs font-semibold text-caution">Not collected {{ when(p.recordedAt) }}: {{ problemText[p.reason] }}{{ p.note ? '. ' + p.note : '' }}{{ p.recordedByName ? ' (' + p.recordedByName + ')' : '' }}</span>
                    }
                  </span>
                </label>
              }
            </fieldset>

            <form (ngSubmit)="collect()" class="flex flex-col gap-3" aria-label="Identity">
              <h3 class="text-sm font-bold">2. Who is this?</h3>
              <p class="text-sm text-slate">Ask for the full name and date of birth. Do not read them out.</p>
              <div class="flex flex-wrap gap-3">
                <label class="flex flex-col gap-1">
                  <span class="text-xs text-slate">Who answers</span>
                  <select name="confirmedBy" [(ngModel)]="confirmedBy" class="min-h-[40px] px-2 border border-line rounded-field text-sm bg-white">
                    <option value="PATIENT">The patient</option>
                    <option value="RELATIVE">A relative</option>
                    <option value="STAFF">Staff who know them</option>
                  </select>
                </label>
                @if (confirmedBy !== 'PATIENT') {
                  <label class="flex flex-col gap-1 grow">
                    <span class="text-xs text-slate">Their name</span>
                    <input name="witness" [(ngModel)]="witness" maxlength="160" class="min-h-[40px] px-3 border border-line rounded-field text-sm" />
                  </label>
                }
              </div>
              <label class="flex items-center gap-2 text-sm">
                <input type="checkbox" name="nameConfirmed" [(ngModel)]="nameConfirmed" />
                The name they said is {{ name(r.patientId) }}
              </label>
              <div class="flex flex-wrap gap-3">
                <label class="flex flex-col gap-1 grow">
                  <span class="text-xs text-slate">Patient's card</span>
                  <!-- A scanner ends with Enter, which must not record the collection. -->
                  <input name="cardNumber" [(ngModel)]="cardNumber" maxlength="64" placeholder="Scan it" autocomplete="off" (keydown.enter)="$event.preventDefault()"
                         class="min-h-[40px] px-3 border border-line rounded-field text-sm font-mono" />
                </label>
                <label class="flex flex-col gap-1">
                  <span class="text-xs text-slate">Date of birth they gave</span>
                  <input name="dateOfBirth" type="date" [(ngModel)]="dateOfBirth" class="min-h-[40px] px-3 border border-line rounded-field text-sm" />
                </label>
              </div>
              <p class="text-xs text-slate">The card or the date of birth is needed as well as the name. Both are compared with the record.</p>
              <button type="submit" [disabled]="busy() || !ready()"
                      class="self-start min-h-[44px] px-4 rounded-control bg-brand text-white text-sm font-bold disabled:opacity-50">
                {{ taking().size === 1 ? 'Specimen collected' : taking().size + ' specimens collected' }}
              </button>
            </form>

            <form (ngSubmit)="report()" class="flex flex-wrap items-end gap-2 border-t border-line pt-4" aria-label="Not collected">
              <label class="flex flex-col gap-1">
                <span class="text-xs text-slate">Could not collect the ticked tests</span>
                <select name="problem" [(ngModel)]="problem" class="min-h-[40px] px-2 border border-line rounded-field text-sm bg-white">
                  <option value="">Choose the reason</option>
                  @for (p of problems; track p) { <option [value]="p">{{ problemText[p] }}</option> }
                </select>
              </label>
              <label class="flex flex-col gap-1 grow">
                <span class="text-xs text-slate">Note{{ problem === 'OTHER' ? '' : ' (optional)' }}</span>
                <input name="problemNote" [(ngModel)]="problemNote" maxlength="255" class="min-h-[40px] px-3 border border-line rounded-field text-sm" />
              </label>
              <button type="submit" [disabled]="busy() || !problem || !taking().size || (problem === 'OTHER' && !problemNote.trim())"
                      class="min-h-[40px] px-4 rounded-control border border-line text-sm font-bold disabled:opacity-50">Save reason</button>
            </form>
          </section>
        }
      </div>

      @if (collected().length) {
        <section class="bg-white border border-line rounded-card" aria-label="On the way to the laboratory">
          <h2 class="text-sm font-bold px-4 pt-4 pb-2">On the way to the laboratory · {{ collected().length }}</h2>
          <ul>
            @for (c of collected(); track c.sampleId) {
              <li class="border-t border-line px-4 py-3 flex flex-wrap items-center gap-x-4 gap-y-2 text-sm">
                <span class="font-mono font-semibold">{{ c.barcode }}</span>
                <span class="grow min-w-[200px]"><span class="font-semibold">{{ name(c.patientId) }}</span>&ngsp;<span class="text-slate">· {{ c.testName }} · {{ c.specimenType }}</span>
                  <span class="block text-xs text-slate">Collected {{ when(c.collectedAt) }}{{ c.collectedByName ? ' by ' + c.collectedByName : '' }}</span></span>
                @if (c.labelsPrinted === 0) {
                  <span class="text-xs font-bold text-caution">Label not printed</span>
                  <button type="button" (click)="print([c])" [disabled]="busy()" [attr.aria-label]="'Print label ' + c.barcode"
                          class="min-h-[34px] px-3 rounded-field border border-brand text-brand-deep text-xs font-bold disabled:opacity-50">Print label</button>
                } @else if (reprinting() === c.sampleId) {
                  <form (ngSubmit)="print([c], reprintReason)" class="flex items-center gap-2">
                    <input name="reprintReason" [(ngModel)]="reprintReason" maxlength="255" placeholder="Why another label" aria-label="Why another label"
                           class="min-h-[34px] px-3 border border-line rounded-field text-xs" />
                    <button type="submit" [disabled]="busy() || !reprintReason.trim()"
                            class="min-h-[34px] px-3 rounded-field border border-brand text-brand-deep text-xs font-bold disabled:opacity-50">Print</button>
                  </form>
                } @else {
                  <button type="button" (click)="reprinting.set(c.sampleId); reprintReason = ''" [attr.aria-label]="'Print label ' + c.barcode + ' again'"
                          class="min-h-[34px] px-2 text-xs font-semibold underline">Print again</button>
                }
              </li>
            }
          </ul>
        </section>
      }

      <!-- Drawn off the screen, copied to the print page. -->
      <div #labelArea class="hidden" aria-hidden="true">
        @for (l of labels(); track l.sampleId) { <selam-specimen-label [label]="l" [zone]="zone()" /> }
      </div>
    </div>
  `
})
export class CollectionComponent implements OnInit {
  private readonly lab = inject(LaboratoryService);
  private readonly appointments = inject(AppointmentService);
  private readonly cards = inject(PatientCardService);
  private readonly auth = inject(AuthService);
  private readonly directory = inject(FacilityDirectory);
  private readonly injector = inject(Injector);
  private readonly destroyed = inject(DestroyRef);
  private readonly labelArea = viewChild<ElementRef<HTMLElement>>('labelArea');

  readonly problemText = PROBLEM_TEXT;
  readonly problems = Object.keys(PROBLEM_TEXT) as ProblemReason[];
  readonly priorityName = PRIORITY_NAME;
  readonly priorityStyle = PRIORITY_STYLE;

  readonly waiting = signal<WaitingSpecimen[]>([]);
  readonly collected = signal<CollectedSpecimen[]>([]);
  readonly patients = signal<Map<string, PatientSummary>>(new Map());
  readonly specimen = signal<string | null>(null);
  readonly chosen = signal<string | null>(null);
  readonly taking = signal<Set<string>>(new Set());
  readonly labelling = signal<CollectedSpecimen[]>([]);
  readonly printed = signal(false);
  readonly labels = signal<TubeLabel[]>([]);
  readonly reprinting = signal<string | null>(null);
  readonly busy = signal(false);
  readonly loading = signal(true);
  readonly error = signal<string | null>(null);
  readonly zone = computed(() => {
    const id = this.auth.facilityId();
    return id ? this.directory.byId().get(id)?.timeZone : undefined;
  });

  /** Every specimen waiting, with how many, whatever the filter. */
  readonly specimens = computed(() => {
    const counts = new Map<string, number>();
    for (const w of this.waiting()) counts.set(w.specimenType, (counts.get(w.specimenType) ?? 0) + 1);
    return [...counts].map(([name, count]) => ({ name, count })).sort((a, b) => b.count - a.count || a.name.localeCompare(b.name));
  });
  /** One entry per patient. The rows arrive most urgent first, so each patient stands where their most urgent test does. */
  readonly rounds = computed<Round[]>(() => {
    const by = new Map<string, WaitingSpecimen[]>();
    for (const w of this.waiting()) {
      if (this.specimen() && w.specimenType !== this.specimen()) continue;
      by.set(w.patientId, [...(by.get(w.patientId) ?? []), w]);
    }
    return [...by].map(([patientId, rows]) => ({ patientId, rows }));
  });
  /** Everything the chosen patient needs, even when the list is filtered: one visit, not two. */
  readonly round = computed<Round | null>(() => {
    const rows = this.waiting().filter((w) => w.patientId === this.chosen());
    return rows.length ? { patientId: rows[0].patientId, rows } : null;
  });

  findCard = '';
  nameConfirmed = false;
  confirmedBy: ConfirmedBy = 'PATIENT';
  witness = '';
  cardNumber = '';
  dateOfBirth = '';
  problem: ProblemReason | '' = '';
  problemNote = '';
  reprintReason = '';

  ngOnInit(): void {
    this.load();
    // Orders and rejections arrive while the list is open on the ward.
    const timer = setInterval(() => { if (!this.busy()) this.load(true); }, 60_000);
    this.destroyed.onDestroy(() => clearInterval(timer));
  }

  load(quiet = false): void {
    this.loading.set(true);
    this.lab.collection().subscribe({
      next: (c) => {
        this.loading.set(false);
        this.waiting.set(c.waiting);
        this.collected.set(c.collected);
        if (this.specimen() && !c.waiting.some((w) => w.specimenType === this.specimen())) this.specimen.set(null);
        // Never leaves something ticked that is no longer waiting.
        const open = new Set(c.waiting.map((w) => w.id));
        this.taking.update((t) => new Set([...t].filter((id) => open.has(id))));
        this.lookUp([...c.waiting, ...c.collected].map((r) => r.patientId));
      },
      error: (e) => { this.loading.set(false); if (!quiet) this.error.set(refusal(e)); }
    });
  }

  choose(patientId: string): void {
    this.error.set(null);
    this.labelling.set([]);
    this.chosen.set(patientId);
    this.taking.set(new Set(this.waiting().filter((w) => w.patientId === patientId).map((w) => w.id)));
    // The last patient's answers must never be sent for this one.
    this.nameConfirmed = false;
    this.confirmedBy = 'PATIENT';
    this.witness = this.cardNumber = this.dateOfBirth = this.problemNote = '';
    this.problem = '';
  }

  find(): void {
    const card = this.findCard.trim();
    this.busy.set(true);
    this.error.set(null);
    this.cards.lookup(card).subscribe({
      next: (found) => {
        this.busy.set(false);
        this.findCard = '';
        if (!this.waiting().some((w) => w.patientId === found.id)) {
          this.error.set(`${found.patient.fullName} has no specimen waiting here.`);
          return;
        }
        this.choose(found.id);
        this.cardNumber = card;
      },
      error: (e) => { this.busy.set(false); this.findCard = ''; this.error.set(refusal(e)); }
    });
  }

  toggle(id: string): void {
    this.taking.update((t) => {
      const next = new Set(t);
      if (!next.delete(id)) next.add(id);
      return next;
    });
  }

  ready(): boolean {
    return this.taking().size > 0 && this.nameConfirmed && (!!this.cardNumber.trim() || !!this.dateOfBirth)
      && (this.confirmedBy === 'PATIENT' || !!this.witness.trim());
  }

  collect(): void {
    const patientId = this.chosen();
    if (!patientId || !this.ready()) return;
    this.send(this.lab.collect(patientId, [...this.taking()], {
      nameConfirmed: this.nameConfirmed, confirmedBy: this.confirmedBy,
      confirmedByName: this.confirmedBy === 'PATIENT' ? null : this.witness.trim(),
      cardNumber: this.cardNumber.trim() || null, dateOfBirth: this.dateOfBirth || null
    }), (done) => {
      this.chosen.set(null);
      this.printed.set(false);
      this.labelling.set(done);
      this.load();
    });
  }

  report(): void {
    if (!this.problem) return;
    this.send(this.lab.collectionProblem([...this.taking()], this.problem, this.problemNote.trim() || null), () => {
      this.chosen.set(null);
      this.load();
    });
  }

  print(specimens: CollectedSpecimen[], reason = ''): void {
    this.send(this.lab.labels(specimens.map((s) => s.sampleId), reason.trim() || null), (labels) => {
      this.labels.set(labels);
      this.reprinting.set(null);
      this.printed.set(true);
      this.load();
      afterNextRender(() => {
        const drawn = this.labelArea()?.nativeElement.querySelectorAll<HTMLElement>('.specimen-label');
        if (drawn?.length) printOnly([...drawn], LABEL_PAGE_CSS);
      }, { injector: this.injector });
    });
  }

  name(id: string): string {
    const p = this.patients().get(id);
    return p?.fullName ?? (p?.restricted ? 'Restricted record' : 'Patient');
  }

  testsOf(r: Round): string {
    return r.rows.map((w) => `${w.testName} (${w.specimenType})`).join(', ');
  }

  again(r: Round): boolean {
    return r.rows.some((w) => w.rejectionReason);
  }

  when(instant: string | null): string {
    return instant ? dayAndTime(instant, this.zone()) : '';
  }

  private send<T>(request: Observable<T>, done: (v: T) => void): void {
    this.busy.set(true);
    this.error.set(null);
    request.subscribe({
      next: (v) => { this.busy.set(false); done(v); },
      error: (e) => { this.busy.set(false); this.error.set(refusal(e)); }
    });
  }

  private lookUp(ids: string[]): void {
    const missing = [...new Set(ids)].filter((id) => !this.patients().has(id));
    if (!missing.length) return;
    this.appointments.patients(missing).subscribe({
      next: (found) => this.patients.update((m) => new Map([...m, ...found])),
      error: () => undefined
    });
  }
}
