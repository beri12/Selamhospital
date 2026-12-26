import { CommonModule } from '@angular/common';
import { ChangeDetectionStrategy, Component, computed, ElementRef, inject, OnInit, signal, ViewChild } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { AuthService } from '../../core/auth/auth.service';
import { FacilityDirectory } from '../../core/organization/facility-directory.service';
import { PatientSummary, dayAndTime } from '../appointments/appointment.models';
import { AppointmentService, refusal } from '../appointments/appointment.service';
import {
  FLAG_TEXT, LabOrder, LabTest, Result, STATUS_TEXT, Stage, WorklistRow, critical, flagStyle, rangeText
} from './laboratory.models';
import { LaboratoryService } from './laboratory.service';

interface StageDef { key: Stage; label: string; permissions: string[] }

const STAGES: StageDef[] = [
  { key: 'collect', label: 'To collect', permissions: ['lab.collect'] },
  { key: 'receive', label: 'To receive', permissions: ['lab.process'] },
  { key: 'enter', label: 'To enter', permissions: ['lab.process'] },
  { key: 'verify', label: 'To verify', permissions: ['lab.verify'] },
  { key: 'released', label: 'Released', permissions: ['lab.process', 'lab.verify'] }
];

const PRIORITY_STYLE: Record<string, string> = {
  STAT: 'bg-[#C0392B] text-white', URGENT: 'bg-[#E67E22] text-white', ROUTINE: 'bg-canvas text-slate'
};

/**
 * The laboratory's day: specimens to collect, to receive by scanning, results
 * to enter and to verify. Each step shows only to those who may do it, and the
 * service checks again. On the receive step the barcode field keeps focus,
 * because a scanner sends the code and Enter into whatever has it.
 */
@Component({
    changeDetection: ChangeDetectionStrategy.Eager,
    selector: 'selam-lab-worklist',
    imports: [CommonModule, FormsModule, RouterLink],
    template: `
    <div class="flex flex-col gap-5">
      <div class="flex flex-wrap gap-4 items-end justify-between">
        <div>
          <h1 class="font-display text-3xl font-bold tracking-tight mb-1">Laboratory</h1>
          <p class="text-sm text-mute">{{ rows().length }} {{ rows().length === 1 ? 'order' : 'orders' }} at this step, most urgent first</p>
        </div>
        @if (canManageTests) {
          <a routerLink="/laboratory/tests" class="text-sm font-semibold underline">Tests and ranges</a>
        }
      </div>

      @if (error()) {
        <p role="alert" class="text-sm text-critical bg-[#FBEAE9] border border-[#F0C9C6] rounded-field px-3 py-2">{{ error() }}</p>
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

      @if (stage() === 'receive') {
        <form (ngSubmit)="scan()" class="flex flex-wrap items-center gap-2">
          <label class="flex items-center gap-2 min-h-[44px] px-3.5 border-2 border-brand rounded-control bg-brand-soft min-w-[300px]">
            <span class="sr-only">Specimen barcode</span>
            <input #scanner type="text" name="barcode" placeholder="Scan the specimen barcode" autocomplete="off"
                   [(ngModel)]="barcode" class="flex-1 min-w-0 bg-transparent text-sm text-brand-deep outline-none font-mono" />
          </label>
          <button type="submit" [disabled]="busy() || !barcode.trim()"
                  class="min-h-[44px] px-4 rounded-control bg-brand text-white text-sm font-bold disabled:opacity-50">Receive</button>
        </form>
      }

      <div class="flex flex-wrap gap-5 items-start">
        <div class="flex-[1_1_480px] min-w-0 bg-white border border-line rounded-card overflow-x-auto">
          <table class="w-full min-w-[560px] border-collapse text-sm">
            <thead>
              <tr class="bg-[#F7FAFB] text-left text-[11px] uppercase tracking-wider text-mute">
                <th scope="col" class="px-4 py-3 border-b border-line">Priority</th>
                <th scope="col" class="px-4 py-3 border-b border-line">Patient</th>
                <th scope="col" class="px-4 py-3 border-b border-line">Test</th>
                <th scope="col" class="px-4 py-3 border-b border-line">{{ stage() === 'released' ? 'Released' : 'Ordered' }}</th>
              </tr>
            </thead>
            <tbody>
              @for (row of rows(); track row.id) {
                <tr class="cursor-pointer" [class.bg-brand-soft]="selected()?.id === row.id" (click)="open(row.id)">
                  <td class="px-4 py-3 border-b border-[#EEF3F5]">
                    <span class="inline-block px-2 py-0.5 rounded-full text-xs font-bold" [class]="priorityStyle(row.priority)">{{ row.priority }}</span>
                    @if (row.criticalPending) { <span class="ml-1 text-xs font-bold text-critical">Critical</span> }
                    @if (row.amendment) { <span class="ml-1 text-xs font-bold text-[#8A4B00]">Amendment</span> }
                  </td>
                  <td class="px-4 py-3 border-b border-[#EEF3F5]">
                    <button type="button" class="text-left font-semibold underline-offset-2 hover:underline" (click)="open(row.id); $event.stopPropagation()">
                      {{ patientName(row.patientId) }}
                    </button>
                    <div class="text-xs text-mute tabular-nums">{{ patients().get(row.patientId)?.medicalRecordNumber }}</div>
                  </td>
                  <td class="px-4 py-3 border-b border-[#EEF3F5]">
                    <div>{{ row.testName }}</div>
                    <div class="text-xs text-mute">{{ row.specimenType }}{{ row.barcode ? ' · ' + row.barcode : '' }}</div>
                  </td>
                  <td class="px-4 py-3 border-b border-[#EEF3F5] text-slate tabular-nums">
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
            @if (o.refusedReason) { <p class="text-sm text-critical">{{ o.refusedReason }}</p> }

            @if (o.samples.length) {
              <ul class="text-sm flex flex-col gap-1" aria-label="Specimens">
                @for (s of o.samples; track s.id) {
                  <li [class.text-mute]="s.status === 'REJECTED'">
                    <span class="font-mono font-semibold">{{ s.barcode }}</span>
                    · {{ s.status === 'REJECTED' ? 'rejected: ' + s.rejectionReason : s.status === 'RECEIVED' ? 'received ' + when(s.receivedAt) : 'collected ' + when(s.collectedAt) + (s.collectedByName ? ' by ' + s.collectedByName : '') }}
                  </li>
                }
              </ul>
            }

            @if (o.status === 'AWAITING_COLLECTION' && canCollect) {
              <button type="button" (click)="collect(o)" [disabled]="busy()"
                      class="self-start min-h-[40px] px-4 rounded-control bg-brand text-white text-sm font-bold disabled:opacity-50">
                Collect specimen ({{ o.specimenType }})
              </button>
            }
            @if ((o.status === 'COLLECTED' || o.status === 'RECEIVED') && canProcess) {
              <form (ngSubmit)="reject(o)" class="flex flex-wrap items-end gap-2">
                <label class="flex flex-col gap-1 grow">
                  <span class="text-xs text-slate">Reject the specimen, with the reason</span>
                  <input [(ngModel)]="rejectReason" name="rejectReason" maxlength="255" placeholder="Haemolysed, clotted, unlabelled…"
                         class="min-h-[36px] px-3 border border-line rounded-field text-sm" />
                </label>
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
                    <tr class="border-t border-[#EEF3F5]">
                      <td class="py-2">{{ r.analyteName }}</td>
                      <td class="py-2 tabular-nums font-semibold">
                        {{ r.numericValue ?? r.textValue }} {{ r.unit }}
                        @if (r.flag && r.flag !== 'NORMAL') {
                          <span class="ml-1 text-xs px-1.5 py-0.5 rounded-full font-bold" [class]="flagStyle(r.flag)">{{ flagText[r.flag] }}</span>
                        }
                      </td>
                      <td class="py-2 text-xs text-slate">{{ range(r) }}<div class="text-mute">{{ r.rangeLabel ?? (r.numericValue != null ? 'No range for this patient' : '') }}</div></td>
                      <td class="py-2 text-xs text-slate">
                        {{ r.status === 'VERIFIED' ? 'Verified by ' + r.verifiedByName : 'Entered by ' + r.enteredByName }}
                        @if (r.criticalCalledTo) { <div>Called to {{ r.criticalCalledTo }}</div> }
                        @if (r.amendmentReason) { <div>Amendment: {{ r.amendmentReason }}</div> }
                      </td>
                    </tr>
                  }
                </tbody>
              </table>
            }

            @if (o.criticalPending && (canProcess || canVerify)) {
              <form (ngSubmit)="call(o)" class="flex flex-col gap-2 border border-[#F0C9C6] bg-[#FBEAE9] rounded-field p-3">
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
                <h3 class="text-sm font-bold">{{ o.status === 'RELEASED' ? 'Amend the released results' : o.pendingEntry ? 'Correct the results' : 'Enter results' }}</h3>
                @for (a of t.analytes; track a.code) {
                  <label class="flex flex-wrap items-center gap-2">
                    <span class="w-44 text-sm">{{ a.name }}</span>
                    @if (a.resultType === 'NUMERIC') {
                      <input type="text" inputmode="decimal" [(ngModel)]="values[a.code]" [name]="'v-' + a.code" [attr.name]="'v-' + a.code"
                             class="min-h-[36px] w-32 px-3 border border-line rounded-field text-sm tabular-nums" />
                      <span class="text-xs text-slate">{{ a.unit }}{{ a.decimals != null ? ' · ' + a.decimals + ' decimal places' : '' }}</span>
                    } @else {
                      <input type="text" [(ngModel)]="values[a.code]" [name]="'v-' + a.code" [attr.name]="'v-' + a.code" maxlength="500"
                             class="min-h-[36px] grow px-3 border border-line rounded-field text-sm" />
                    }
                  </label>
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
    </div>
  `
})
export class WorklistComponent implements OnInit {
  private readonly lab = inject(LaboratoryService);
  private readonly appointments = inject(AppointmentService);
  private readonly auth = inject(AuthService);
  private readonly directory = inject(FacilityDirectory);

  @ViewChild('scanner') scanner?: ElementRef<HTMLInputElement>;

  readonly canCollect = this.auth.hasPermission('lab.collect');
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
  readonly amending = signal(false);
  readonly busy = signal(false);
  readonly loading = signal(false);
  readonly error = signal<string | null>(null);
  private readonly zone = computed(() => {
    const id = this.auth.facilityId();
    return id ? this.directory.byId().get(id)?.timeZone : undefined;
  });

  barcode = '';
  rejectReason = '';
  calledTo = '';
  readBack = false;
  amendmentReason = '';
  values: Record<string, string> = {};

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
    this.act(this.lab.receive(code), () => { this.barcode = ''; this.scanner?.nativeElement.focus(); },
      () => { this.barcode = ''; this.scanner?.nativeElement.focus(); });
  }

  collect(o: LabOrder): void {
    this.act(this.lab.collect(o.id));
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
    const results = t.analytes.map((a) => a.resultType === 'NUMERIC'
      ? { analyteCode: a.code, numericValue: (this.values[a.code] ?? '').trim().replace(',', '.') }
      : { analyteCode: a.code, textValue: (this.values[a.code] ?? '').trim() });
    this.act(this.lab.enterResults(o.id, results, pending?.entryId ?? null,
      o.status === 'RELEASED' ? this.amendmentReason.trim() : null), () => { this.amendmentReason = ''; });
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
