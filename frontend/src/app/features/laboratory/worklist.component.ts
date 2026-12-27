import { CommonModule } from '@angular/common';
import { ChangeDetectionStrategy, Component, computed, ElementRef, inject, OnInit, signal, ViewChild } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { AuthService } from '../../core/auth/auth.service';
import { FacilityDirectory } from '../../core/organization/facility-directory.service';
import { PatientSummary, dayAndTime } from '../appointments/appointment.models';
import { AppointmentService, refusal } from '../appointments/appointment.service';
import {
  AnalyserReading, CONDITION_TEXT, FLAG_TEXT, LabOrder, LabTest, PRIORITY_STYLE, Result, STATUS_TEXT, SpecimenCondition, Stage, WorklistRow, critical,
  flagStyle, identityText, rangeText
} from './laboratory.models';
import { CollectionComponent } from './collection.component';
import { LaboratoryService } from './laboratory.service';

interface StageDef { key: Stage; label: string; permissions: string[] }

const STAGES: StageDef[] = [
  { key: 'collect', label: 'To collect', permissions: ['lab.collect'] },
  { key: 'receive', label: 'To receive', permissions: ['lab.process'] },
  { key: 'enter', label: 'To enter', permissions: ['lab.process'] },
  { key: 'verify', label: 'To verify', permissions: ['lab.verify'] },
  { key: 'released', label: 'Released', permissions: ['lab.process', 'lab.verify'] }
];

/**
 * The laboratory's day: specimens to collect, to receive by scanning, results
 * to enter and to verify. Each step shows only to those who may do it, and the
 * service checks again. On the receive step the barcode field keeps focus,
 * because a scanner sends the code and Enter into whatever has it.
 */
@Component({
    changeDetection: ChangeDetectionStrategy.Eager,
    selector: 'selam-lab-worklist',
    imports: [CommonModule, FormsModule, RouterLink, CollectionComponent],
    template: `
    <div class="flex flex-col gap-5">
      <div class="flex flex-wrap gap-4 items-end justify-between">
        <div>
          <h1 class="font-display text-3xl font-bold tracking-tight mb-1">Laboratory</h1>
          <p class="text-sm text-mute">@if (stage() === 'collect') { Specimens to collect, most urgent first } @else { {{ rows().length }} {{ rows().length === 1 ? 'order' : 'orders' }} at this step, most urgent first }</p>
        </div>
        <div class="flex gap-4">
          @if (canProcess || canVerify || canManageTests) {
            <a routerLink="/laboratory/analysers" class="text-sm font-semibold underline">Analysers</a>
          }
          @if (canManageTests) {
            <a routerLink="/laboratory/tests" class="text-sm font-semibold underline">Tests and ranges</a>
          }
        </div>
      </div>

      @if (error()) {
        <p role="alert" class="text-sm text-critical bg-danger-soft border border-danger/30 rounded-field px-3 py-2">{{ error() }}</p>
      }

      <div class="flex flex-wrap gap-2" role="tablist" aria-label="Steps">
        @for (s of stages; track s.key) {
          <button type="button" role="tab" [attr.aria-selected]="stage() === s.key" (click)="setStage(s.key)"
                  class="min-h-[40px] px-3.5 rounded-field text-[12.5px] font-semibold border"
                  [class]="stage() === s.key ? 'bg-brand-soft text-brand-deep border-brand' : 'bg-white text-slate border-line'">
            {{ s.label }}
          </button>
        }
      </div>

      @if (stage() === 'collect') {
        <selam-collection />
      } @else {
      @if (stage() === 'receive') {
        <form (ngSubmit)="scan()" class="flex flex-wrap items-center gap-2">
          <label class="flex items-center gap-2 min-h-[44px] px-3.5 border-2 border-brand rounded-control bg-brand-soft min-w-[300px]">
            <span class="sr-only">Specimen barcode</span>
            <input #scanner type="text" name="barcode" placeholder="Scan the specimen barcode" autocomplete="off"
                   [(ngModel)]="barcode" class="flex-1 min-w-0 bg-transparent text-sm text-brand-deep outline-none font-mono" />
          </label>
          <label class="flex items-center gap-2 text-sm">
            <span class="text-slate">Condition</span>
            <select name="condition" [(ngModel)]="condition" class="min-h-[44px] px-2 border border-line rounded-control text-sm bg-white">
              @for (c of conditions; track c) { <option [value]="c">{{ conditionText[c] }}</option> }
            </select>
          </label>
          @if (condition !== 'GOOD') {
            <input name="conditionNote" [(ngModel)]="conditionNote" maxlength="255" aria-label="Note on the condition"
                   [placeholder]="condition === 'OTHER' ? 'What is wrong' : 'Note (optional)'" class="min-h-[44px] px-3 border border-line rounded-control text-sm" />
          }
          <button type="submit" [disabled]="busy() || !barcode.trim() || (condition === 'OTHER' && !conditionNote.trim())"
                  class="min-h-[44px] px-4 rounded-control bg-brand text-white text-sm font-bold disabled:opacity-50">Receive</button>
        </form>
      }

      <div class="flex flex-wrap gap-5 items-start">
        <div class="flex-[1_1_480px] min-w-0 bg-white border border-line rounded-card overflow-x-auto">
          <table class="w-full min-w-[560px] border-collapse text-sm">
            <thead>
              <tr class="bg-canvas text-left text-[11px] uppercase tracking-wider text-mute">
                <th scope="col" class="px-4 py-3 border-b border-line">Priority</th>
                <th scope="col" class="px-4 py-3 border-b border-line">Patient</th>
                <th scope="col" class="px-4 py-3 border-b border-line">Test</th>
                <th scope="col" class="px-4 py-3 border-b border-line">{{ stage() === 'released' ? 'Released' : 'Ordered' }}</th>
              </tr>
            </thead>
            <tbody>
              @for (row of rows(); track row.id) {
                <tr class="cursor-pointer" [class.bg-brand-soft]="selected()?.id === row.id" (click)="open(row.id)">
                  <td class="px-4 py-3 border-b border-line">
                    <span class="inline-block px-2 py-0.5 rounded-full text-xs font-bold" [class]="priorityStyle(row.priority)">{{ row.priority }}</span>
                    @if (row.criticalPending) { <span class="ml-1 text-xs font-bold text-critical">Critical</span> }
                    @if (row.amendment) { <span class="ml-1 text-xs font-bold text-caution">Amendment</span> }
                  </td>
                  <td class="px-4 py-3 border-b border-line">
                    <button type="button" class="text-left font-semibold underline-offset-2 hover:underline" (click)="open(row.id); $event.stopPropagation()">
                      {{ patientName(row.patientId) }}
                    </button>
                    <div class="text-xs text-mute tabular-nums">{{ patients().get(row.patientId)?.medicalRecordNumber }}</div>
                  </td>
                  <td class="px-4 py-3 border-b border-line">
                    <div>{{ row.testName }}</div>
                    <div class="text-xs text-mute">{{ row.specimenType }}{{ row.barcode ? ' · ' + row.barcode : '' }}</div>
                    @if (row.analyserSent) { <div class="text-xs font-semibold text-brand-deep">Analyser results waiting</div> }
                  </td>
                  <td class="px-4 py-3 border-b border-line text-slate tabular-nums">
                    {{ when(stage() === 'released' ? row.releasedAt : row.orderedAt) }}
                    <div class="text-xs text-mute">{{ row.orderingClinicianName }}</div>
                  </td>
                </tr>
              } @empty {
                <tr><td colspan="4" class="px-5 py-12 text-center text-sm text-slate">{{ loading() ? 'Loading…' : 'Nothing is waiting at this step.' }}</td></tr>
              }
            </tbody>
          </table>
        </div>

        @if (selected(); as o) {
          <section class="flex-[1_1_420px] min-w-0 bg-white border border-line rounded-card p-5 flex flex-col gap-4" aria-label="Order">
            <div class="flex flex-wrap items-baseline gap-x-3 gap-y-1">
              <h2 class="text-lg font-bold mr-auto">{{ o.testName }}</h2>
              <span class="text-xs font-bold px-2 py-0.5 rounded-full" [class]="priorityStyle(o.priority)">{{ o.priority }}</span>
              <span class="text-sm text-slate">{{ statusText[o.status] }}</span>
            </div>
            <p class="text-sm text-slate">
              {{ patientName(o.patientId) }} · ordered {{ when(o.orderedAt) }}{{ o.orderingClinicianName ? ' by ' + o.orderingClinicianName : '' }}
            </p>
            @if (o.clinicalIndication) { <p class="text-sm"><span class="text-slate">Why it was asked for:</span> {{ o.clinicalIndication }}</p> }
            @if (o.instructions) { <p class="text-sm"><span class="text-slate">Note from the doctor:</span> {{ o.instructions }}</p> }
            @if (o.refusedReason) { <p class="text-sm text-critical">{{ o.refusedReason }}</p> }

            @if (o.samples.length) {
              <ul class="text-sm flex flex-col gap-1" aria-label="Specimens">
                @for (s of o.samples; track s.id) {
                  <li [class.text-mute]="s.status === 'REJECTED'">
                    <span class="font-mono font-semibold">{{ s.barcode }}</span>
                    · {{ s.status === 'REJECTED' ? 'rejected: ' + s.rejectionReason : s.status === 'RECEIVED' ? 'received ' + when(s.receivedAt) : 'collected ' + when(s.collectedAt) + (s.collectedByName ? ' by ' + s.collectedByName : '') }}
                    @if (s.condition && s.condition !== 'GOOD') { <span class="font-bold text-caution">· {{ conditionText[s.condition] }}{{ s.conditionNote ? ': ' + s.conditionNote : '' }}</span> }
                    @if (identity(s); as i) { <div class="text-xs text-slate">{{ i }}</div> }
                  </li>
                }
              </ul>
            }

            @if ((o.status === 'COLLECTED' || o.status === 'RECEIVED') && canProcess) {
              <form (ngSubmit)="reject(o)" class="flex flex-wrap items-end gap-2">
                <label class="flex flex-col gap-1 grow">
                  <span class="text-xs text-slate">Reject the specimen, with the reason</span>
                  <input [(ngModel)]="rejectReason" name="rejectReason" maxlength="255" placeholder="Haemolysed, clotted, unlabelled…" list="rejectReasons"
                         class="min-h-[36px] px-3 border border-line rounded-field text-sm" />
                </label>
                <datalist id="rejectReasons">
                  @for (r of rejectReasons; track r) { <option [value]="r"></option> }
                </datalist>
                <button type="submit" [disabled]="busy() || !rejectReason.trim()"
                        class="min-h-[36px] px-4 rounded-control border border-line text-xs font-bold disabled:opacity-50">Reject</button>
              </form>
            }

            @if (o.results.length) {
              <table class="w-full text-sm border-collapse" aria-label="Results">
                <thead>
                  <tr class="text-left text-[11px] uppercase tracking-wider text-mute">
                    <th scope="col" class="py-1.5">Analyte</th><th scope="col">Result</th><th scope="col">Reference</th><th scope="col">State</th>
                  </tr>
                </thead>
                <tbody>
                  @for (r of o.results; track r.id) {
                    <tr class="border-t border-line">
                      <td class="py-2">{{ r.analyteName }}</td>
                      <td class="py-2 tabular-nums font-semibold">
                        {{ r.numericValue ?? r.textValue }} {{ r.unit }}
                        @if (r.flag && r.flag !== 'NORMAL') {
                          <span class="ml-1 text-xs px-1.5 py-0.5 rounded-full font-bold" [class]="flagStyle(r.flag)">{{ flagText[r.flag] }}</span>
                        }
                      </td>
                      <td class="py-2 text-xs text-slate">{{ range(r) }}<div class="text-mute">{{ r.rangeLabel ?? (r.numericValue != null ? 'No range for this patient' : '') }}</div></td>
                      <td class="py-2 text-xs text-slate">
                        {{ r.status === 'VERIFIED' ? 'Verified by ' + r.verifiedByName : (r.analyserName ? 'Accepted by ' : 'Entered by ') + r.enteredByName }}
                        @if (r.analyserName) { <div>From {{ r.analyserName }}</div> }
                        @if (r.criticalCalledTo) { <div>Called to {{ r.criticalCalledTo }}</div> }
                        @if (r.amendmentReason) { <div>Amendment: {{ r.amendmentReason }}</div> }
                      </td>
                    </tr>
                  }
                </tbody>
              </table>
            }

            @if (o.criticalPending && (canProcess || canVerify)) {
              <form (ngSubmit)="call(o)" class="flex flex-col gap-2 border border-danger/30 bg-danger-soft rounded-field p-3">
                <p class="text-sm font-bold text-critical">Critical value. Telephone the ward or doctor before release.</p>
                <label class="flex flex-col gap-1">
                  <span class="text-xs text-slate">Who was told</span>
                  <input [(ngModel)]="calledTo" name="calledTo" maxlength="160" placeholder="Name and ward"
                         class="min-h-[36px] px-3 border border-line rounded-field text-sm bg-white" />
                </label>
                <label class="flex items-center gap-2 text-sm">
                  <input type="checkbox" [(ngModel)]="readBack" name="readBack" />
                  They read the values back to me
                </label>
                <button type="submit" [disabled]="busy() || !calledTo.trim() || !readBack"
                        class="self-start min-h-[36px] px-4 rounded-control bg-[#C0392B] text-white text-xs font-bold disabled:opacity-50">Record the call</button>
              </form>
            }

            @if (o.pendingEntry && canVerify) {
              <button type="button" (click)="verify(o)" [disabled]="busy() || o.criticalPending"
                      class="self-start min-h-[40px] px-4 rounded-control bg-brand text-white text-sm font-bold disabled:opacity-50">
                Verify and release
              </button>
            }

            @if (o.status === 'RELEASED' && !o.pendingEntry && canProcess && !amending()) {
              <button type="button" (click)="amending.set(true)"
                      class="self-start min-h-[36px] px-4 rounded-control border border-line text-xs font-bold">Amend results</button>
            }

            @if (canEnter(o) && test(); as t) {
              <form (ngSubmit)="enter(o, t)" class="flex flex-col gap-3 border-t border-line pt-4" aria-label="Enter results">
                <div class="flex flex-wrap items-baseline gap-3">
                  <h3 class="text-sm font-bold mr-auto">{{ o.status === 'RELEASED' ? 'Amend the released results' : o.pendingEntry ? 'Correct the results' : 'Enter results' }}</h3>
                  <button type="button" (click)="loadReadings(o)" class="text-xs font-semibold underline">Check the analysers again</button>
                </div>
                @if (readings().size) {
                  <p class="text-xs text-slate">Compare the analyser's values with the instrument before saving. Saving accepts them in your name.</p>
                }
                @if (unmappedCodes().length) {
                  <p class="text-xs text-caution">Also sent, but not set up for this test: {{ unmappedCodes().join(', ') }}</p>
                }
                @for (a of t.analytes; track a.code) {
                  <div class="flex flex-col gap-1">
                  <label class="flex flex-wrap items-center gap-2">
                    <span class="w-44 text-sm">{{ a.name }}</span>
                    @if (a.resultType === 'NUMERIC') {
                      <input type="text" inputmode="decimal" [ngModel]="values[a.code]" (ngModelChange)="type(a.code, $event)" [name]="'v-' + a.code" [attr.name]="'v-' + a.code"
                             class="min-h-[36px] w-32 px-3 border border-line rounded-field text-sm tabular-nums" />
                      <span class="text-xs text-slate">{{ a.unit }}{{ a.decimals != null ? ' · ' + a.decimals + ' decimal places' : '' }}</span>
                    } @else {
                      <input type="text" [ngModel]="values[a.code]" (ngModelChange)="type(a.code, $event)" [name]="'v-' + a.code" [attr.name]="'v-' + a.code" maxlength="500"
                             class="min-h-[36px] grow px-3 border border-line rounded-field text-sm" />
                    }
                  </label>
                  @if (readings().get(a.code); as r) {
                    <p class="text-xs sm:ml-[184px]" [class]="r.problem ? 'text-caution' : 'text-slate'">
                      @if (r.problem) {
                        {{ r.analyserName }}, {{ when(r.receivedAt) }}: {{ r.problem }} Check the instrument, then type the result.
                      } @else if (accepted[a.code] === r.id) {
                        <span class="font-semibold text-brand-deep">From {{ r.analyserName }}</span>, {{ when(r.receivedAt) }}{{ sent(r) }}
                      } @else {
                        {{ r.analyserName }} sent {{ r.sentValue }} {{ r.sentUnit }}, {{ when(r.receivedAt) }}.
                        <button type="button" (click)="use(r)" class="font-semibold underline">Use it</button>
                      }
                    </p>
                  }
                  </div>
                }
                @if (o.status === 'RELEASED') {
                  <label class="flex flex-col gap-1">
                    <span class="text-xs text-slate">Why the released results are being changed</span>
                    <input [(ngModel)]="amendmentReason" name="amendmentReason" maxlength="500"
                           class="min-h-[36px] px-3 border border-line rounded-field text-sm" />
                  </label>
                }
                <button type="submit" [disabled]="busy() || !complete(t) || (o.status === 'RELEASED' && !amendmentReason.trim())"
                        class="self-start min-h-[40px] px-4 rounded-control border border-brand text-brand-deep text-sm font-bold disabled:opacity-50">
                  Save results
                </button>
              </form>
            }
          </section>
        }
      </div>
      }
    </div>
  `
})
export class WorklistComponent implements OnInit {
  private readonly lab = inject(LaboratoryService);
  private readonly appointments = inject(AppointmentService);
  private readonly auth = inject(AuthService);
  private readonly directory = inject(FacilityDirectory);

  @ViewChild('scanner') scanner?: ElementRef<HTMLInputElement>;

  readonly canProcess = this.auth.hasPermission('lab.process');
  readonly canVerify = this.auth.hasPermission('lab.verify');
  readonly canManageTests = this.auth.hasPermission('lab.catalogue.manage');
  readonly stages = STAGES.filter((s) => s.permissions.some((p) => this.auth.hasPermission(p)));
  readonly statusText = STATUS_TEXT;
  readonly flagText = FLAG_TEXT;
  readonly flagStyle = flagStyle;

  readonly stage = signal<Stage>(this.stages[0]?.key ?? 'collect');
  readonly rows = signal<WorklistRow[]>([]);
  readonly patients = signal<Map<string, PatientSummary>>(new Map());
  readonly selected = signal<LabOrder | null>(null);
  readonly test = signal<LabTest | null>(null);
  /** The newest analyser reading for each analyte of the order shown. */
  readonly readings = signal<Map<string, AnalyserReading>>(new Map());
  readonly unmappedCodes = signal<string[]>([]);
  readonly amending = signal(false);
  readonly busy = signal(false);
  readonly loading = signal(false);
  readonly error = signal<string | null>(null);
  private readonly zone = computed(() => {
    const id = this.auth.facilityId();
    return id ? this.directory.byId().get(id)?.timeZone : undefined;
  });

  readonly conditionText = CONDITION_TEXT;
  readonly conditions = Object.keys(CONDITION_TEXT) as SpecimenCondition[];
  readonly rejectReasons = ['Haemolysed', 'Clotted', 'Too little', 'Unlabelled', 'Label does not match the request', 'Wrong container', 'Leaking', 'Too old'];
  readonly identity = identityText;

  barcode = '';
  /** Set for one specimen and back to good after it, so the next scan never inherits a fault. */
  condition: SpecimenCondition = 'GOOD';
  conditionNote = '';
  rejectReason = '';
  calledTo = '';
  readBack = false;
  amendmentReason = '';
  values: Record<string, string> = {};
  /** Analytes whose value is the analyser's, untouched: the reading being accepted. Typing over one ends that. */
  accepted: Record<string, string | undefined> = {};

  ngOnInit(): void {
    this.load();
  }

  setStage(stage: Stage): void {
    this.stage.set(stage);
    this.selected.set(null);
    this.load();
    if (stage === 'receive') setTimeout(() => this.scanner?.nativeElement.focus());
  }

  load(): void {
    // The collection screen loads its own list.
    if (this.stage() === 'collect') return;
    this.loading.set(true);
    this.lab.worklist(this.stage()).subscribe({
      next: (rows) => {
        this.loading.set(false);
        this.rows.set(rows);
        this.lookUp(rows.map((r) => r.patientId));
      },
      error: (e) => { this.loading.set(false); this.error.set(refusal(e)); }
    });
  }

  open(id: string): void {
    this.error.set(null);
    this.lab.order(id).subscribe({ next: (o) => this.show(o), error: (e) => this.error.set(refusal(e)) });
  }

  scan(): void {
    const code = this.barcode.trim();
    this.act(this.lab.receive(code, this.condition, this.condition === 'GOOD' ? null : this.conditionNote.trim() || null),
      () => { this.barcode = ''; this.condition = 'GOOD'; this.conditionNote = ''; this.scanner?.nativeElement.focus(); },
      () => { this.barcode = ''; this.scanner?.nativeElement.focus(); });
  }

  reject(o: LabOrder): void {
    this.act(this.lab.rejectSpecimen(o.id, this.rejectReason.trim()), () => { this.rejectReason = ''; });
  }

  call(o: LabOrder): void {
    this.act(this.lab.criticalCall(o.id, this.calledTo.trim()), () => { this.calledTo = ''; this.readBack = false; });
  }

  verify(o: LabOrder): void {
    this.act(this.lab.verify(o.id));
  }

  enter(o: LabOrder, t: LabTest): void {
    const pending = o.results.find((r) => r.status === 'ENTERED');
    const results = t.analytes.map((a) => this.accepted[a.code]
      ? { analyteCode: a.code, analyserReadingId: this.accepted[a.code] }
      : a.resultType === 'NUMERIC'
      ? { analyteCode: a.code, numericValue: (this.values[a.code] ?? '').trim().replace(',', '.') }
      : { analyteCode: a.code, textValue: (this.values[a.code] ?? '').trim() });
    this.act(this.lab.enterResults(o.id, results, pending?.entryId ?? null,
      o.status === 'RELEASED' ? this.amendmentReason.trim() : null), () => { this.amendmentReason = ''; });
  }

  type(code: string, value: string): void {
    if (value === this.values[code]) return;
    this.values[code] = value;
    this.accepted[code] = undefined;
  }

  use(r: AnalyserReading): void {
    this.values[r.analyteCode] = String(r.numericValue ?? r.textValue ?? '');
    this.accepted[r.analyteCode] = r.id;
  }

  /** What was sent, when rounding changed it, and the instrument's own flag. */
  sent(r: AnalyserReading): string {
    const rounded = r.numericValue != null && r.sentValue !== String(r.numericValue);
    return (rounded ? ` · sent as ${r.sentValue}` : '') + (r.flags ? ` · instrument flag ${r.flags}` : '');
  }

  /** Fills in what analysers sent, only where nothing has been typed or entered. */
  loadReadings(o: LabOrder): void {
    this.lab.analyserReadings(o.id).subscribe({
      next: (found) => {
        if (this.selected()?.id !== o.id) return;
        this.readings.set(new Map(found.readings.map((r) => [r.analyteCode, r])));
        this.unmappedCodes.set(found.unmappedCodes);
        for (const r of found.readings) {
          const before = this.accepted[r.analyteCode];
          if (o.results.some((x) => x.analyteCode === r.analyteCode)) {
            // Already entered: a newer reading is offered beside the value, and never replaces it by itself.
            if (before !== r.id) this.accepted[r.analyteCode] = undefined;
            continue;
          }
          const untouched = before !== undefined || !(this.values[r.analyteCode] ?? '').trim();
          if (r.problem) {
            // The value accepted before has been overtaken by one that cannot be used.
            if (before !== undefined) this.type(r.analyteCode, '');
          } else if (untouched) {
            this.use(r);
          }
        }
      },
      error: (e) => this.error.set(refusal(e))
    });
  }

  /** A released result is changed only on purpose: the amendment form opens from its button. */
  canEnter(o: LabOrder): boolean {
    if (!this.canProcess) return false;
    if (o.status === 'RELEASED') return o.pendingEntry || this.amending();
    return ['RECEIVED', 'RESULTED'].includes(o.status);
  }

  complete(t: LabTest): boolean {
    return t.analytes.every((a) => (this.values[a.code] ?? '').trim() !== '');
  }

  patientName(id: string): string {
    const p = this.patients().get(id);
    return p?.fullName ?? (p?.restricted ? 'Restricted record' : 'Patient');
  }

  priorityStyle(priority: string): string {
    return PRIORITY_STYLE[priority] ?? '';
  }

  range(r: Result): string {
    return rangeText(r);
  }

  when(instant: string | null): string {
    return instant ? dayAndTime(instant, this.zone()) : '';
  }

  isCritical(r: Result): boolean {
    return critical(r.flag);
  }

  private act(request: ReturnType<LaboratoryService['order']>, after?: () => void, failed?: () => void): void {
    this.busy.set(true);
    this.error.set(null);
    request.subscribe({
      next: (o) => { this.busy.set(false); this.show(o); after?.(); this.load(); },
      error: (e) => { this.busy.set(false); this.error.set(refusal(e)); failed?.(); }
    });
  }

  /** Shows an order; the result form starts from the results waiting, so a correction edits what was entered. */
  private show(o: LabOrder): void {
    const changedOrder = this.selected()?.id !== o.id;
    this.selected.set(o);
    this.lookUp([o.patientId]);
    const pending = o.results.filter((r) => r.status === 'ENTERED');
    const current = pending.length ? pending : o.results;
    this.values = Object.fromEntries(current.map((r) => [r.analyteCode, String(r.numericValue ?? r.textValue ?? '')]));
    this.accepted = Object.fromEntries(current.filter((r) => r.analyserReadingId).map((r) => [r.analyteCode, r.analyserReadingId!]));
    this.readings.set(new Map());
    this.unmappedCodes.set([]);
    if (this.canProcess && ['RECEIVED', 'RESULTED', 'RELEASED'].includes(o.status)) this.loadReadings(o);
    if (changedOrder || o.pendingEntry || o.status !== 'RELEASED') this.amending.set(false);
    if (changedOrder) {
      this.rejectReason = '';
      this.amendmentReason = '';
    }
    if (o.testId && this.canProcess && this.test()?.id !== o.testId) {
      this.test.set(null);
      this.lab.test(o.testId).subscribe({ next: (t) => this.test.set(t), error: (e) => this.error.set(refusal(e)) });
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
