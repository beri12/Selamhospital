import { CommonModule } from '@angular/common';
import { ChangeDetectionStrategy, Component, computed, inject, OnInit, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { Observable } from 'rxjs';
import { AuthService } from '../../core/auth/auth.service';
import { FacilityDirectory } from '../../core/organization/facility-directory.service';
import { PatientSummary, dayAndTime } from '../appointments/appointment.models';
import { AppointmentService, refusal } from '../appointments/appointment.service';
import {
  ContrastRequest, Exam, REACTION_TEXT, STATUS_TEXT, Stage, WorklistRow, addenda, draft, instantAt, modalityName,
  signedReport, todayIn, wallClock
} from './radiology.models';
import { RadiologyService } from './radiology.service';

interface StageDef { key: Stage; label: string; permissions: string[] }

const STAGES: StageDef[] = [
  { key: 'requested', label: 'To book', permissions: ['imaging.perform'] },
  { key: 'scheduled', label: 'Booked', permissions: ['imaging.perform'] },
  { key: 'in-progress', label: 'Being scanned', permissions: ['imaging.perform'] },
  { key: 'to-report', label: 'To report', permissions: ['imaging.report'] },
  { key: 'reported', label: 'Reported', permissions: ['imaging.perform', 'imaging.report'] }
];

const PRIORITY_STYLE: Record<string, string> = {
  STAT: 'bg-[#C0392B] text-white', URGENT: 'bg-[#E67E22] text-white', ROUTINE: 'bg-canvas text-slate'
};

/**
 * The radiology department's day: exams to book, patients arriving, scans in
 * progress, studies to report. Each step shows only to those who may do it,
 * and the service checks again. Images open in the PACS's own viewer; this
 * screen never draws them.
 */
@Component({
    changeDetection: ChangeDetectionStrategy.Eager,
    selector: 'selam-radiology-worklist',
    imports: [CommonModule, FormsModule, RouterLink],
    template: `
    <div class="flex flex-col gap-5">
      <div class="flex flex-wrap gap-4 items-end justify-between">
        <div>
          <h1 class="font-display text-3xl font-bold tracking-tight mb-1">Radiology</h1>
          <p class="text-sm text-mute">{{ rows().length }} {{ rows().length === 1 ? 'exam' : 'exams' }} at this step{{ stage() === 'reported' ? ', the last two days' : ', most urgent first' }}</p>
        </div>
        @if (canManage) {
          <a routerLink="/radiology/procedures" class="text-sm font-semibold underline">Examinations offered</a>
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

      <div class="flex flex-wrap gap-5 items-start">
        <div class="flex-[1_1_480px] min-w-0 bg-white border border-line rounded-card overflow-x-auto">
          <table class="w-full min-w-[560px] border-collapse text-sm">
            <thead>
              <tr class="bg-[#F7FAFB] text-left text-[11px] uppercase tracking-wider text-mute">
                <th scope="col" class="px-4 py-3 border-b border-line">Priority</th>
                <th scope="col" class="px-4 py-3 border-b border-line">Patient</th>
                <th scope="col" class="px-4 py-3 border-b border-line">Examination</th>
                <th scope="col" class="px-4 py-3 border-b border-line">{{ stage() === 'requested' ? 'Ordered' : 'Booked for' }}</th>
              </tr>
            </thead>
            <tbody>
              @for (row of rows(); track row.id) {
                <tr class="cursor-pointer" [class.bg-brand-soft]="selected()?.id === row.id" (click)="open(row.id)">
                  <td class="px-4 py-3 border-b border-[#EEF3F5]">
                    <span class="inline-block px-2 py-0.5 rounded-full text-xs font-bold" [class]="priorityStyle(row.priority)">{{ row.priority }}</span>
                    @if (row.status === 'ARRIVED') { <span class="ml-1 text-xs font-bold text-brand-deep">Arrived</span> }
                    @if (row.draftStarted) { <span class="ml-1 text-xs text-slate">Draft started</span> }
                  </td>
                  <td class="px-4 py-3 border-b border-[#EEF3F5]">
                    <button type="button" class="text-left font-semibold underline-offset-2 hover:underline" (click)="open(row.id); $event.stopPropagation()">
                      {{ patientName(row.patientId) }}
                    </button>
                    <div class="text-xs text-mute tabular-nums">{{ patients().get(row.patientId)?.medicalRecordNumber }}</div>
                  </td>
                  <td class="px-4 py-3 border-b border-[#EEF3F5]">
                    <div>{{ row.procedureName }}</div>
                    <div class="text-xs text-mute">{{ modality(row.modality) }}{{ row.accessionNumber ? ' · ' + row.accessionNumber : '' }}</div>
                  </td>
                  <td class="px-4 py-3 border-b border-[#EEF3F5] text-slate tabular-nums">
                    {{ when(stage() === 'requested' ? row.orderedAt : row.scheduledAt) }}
                    <div class="text-xs text-mute">{{ stage() === 'requested' ? row.orderedByName : row.room }}</div>
                  </td>
                </tr>
              } @empty {
                <tr><td colspan="4" class="px-5 py-12 text-center text-sm text-slate">{{ loading() ? 'Loading…' : 'Nothing is waiting at this step.' }}</td></tr>
              }
            </tbody>
          </table>
        </div>

        @if (selected(); as e) {
          <section class="flex-[1_1_440px] min-w-0 bg-white border border-line rounded-card p-5 flex flex-col gap-4" aria-label="Exam">
            <div class="flex flex-wrap items-baseline gap-x-3 gap-y-1">
              <h2 class="text-lg font-bold mr-auto">{{ e.procedureName }}</h2>
              <span class="text-xs font-bold px-2 py-0.5 rounded-full" [class]="priorityStyle(e.priority)">{{ e.priority }}</span>
              <span class="text-sm text-slate">{{ statusText[e.status] }}</span>
            </div>
            <dl class="grid grid-cols-[max-content_1fr] gap-x-4 gap-y-1 text-sm">
              <dt class="text-slate">Patient</dt>
              <dd>{{ patientName(e.patientId) }}{{ patient(e)?.medicalRecordNumber ? ' · ' + patient(e)?.medicalRecordNumber : '' }}</dd>
              <dt class="text-slate">Ordered</dt>
              <dd>{{ when(e.orderedAt) }}{{ e.orderedByName ? ' by ' + e.orderedByName : '' }}</dd>
              <dt class="text-slate">Clinical question</dt>
              <dd [class.text-mute]="!e.clinicalQuestion">{{ e.clinicalQuestion || 'None given' }}</dd>
              @if (e.accessionNumber) { <dt class="text-slate">Accession</dt><dd class="font-mono font-semibold">{{ e.accessionNumber }}</dd> }
              @if (e.scheduledAt) {
                <dt class="text-slate">Booked</dt>
                <dd>{{ when(e.scheduledAt) }} · {{ e.room }}{{ e.stationAet ? ' · scanner ' + e.stationAet : '' }}</dd>
              }
              @if (e.arrivedAt) { <dt class="text-slate">Arrived</dt><dd>{{ when(e.arrivedAt) }}, identity checked by {{ e.arrivedByName }}</dd> }
              @if (e.startedAt) { <dt class="text-slate">Started</dt><dd>{{ when(e.startedAt) }} by {{ e.startedByName }}</dd> }
              @if (e.completedAt) { <dt class="text-slate">Completed</dt><dd>{{ when(e.completedAt) }} by {{ e.completedByName }}</dd> }
            </dl>
            @if (e.refusedReason) { <p class="text-sm text-critical">{{ e.refusedReason }}</p> }
            @if (e.cancelledReason) { <p class="text-sm text-slate">Cancelled {{ when(e.cancelledAt) }}: {{ e.cancelledReason }}</p> }
            @if (e.contrastPolicy === 'REQUIRED' && !e.contrast.length && !finished(e)) {
              <p class="text-sm text-[#8A4B00]">This examination uses contrast. Record it before completing the scan.</p>
            }

            <!-- The scanner's worklist -->
            @if (e.worklistStatus === 'SENT' && (e.status === 'SCHEDULED' || e.status === 'ARRIVED')) {
              <p class="text-sm text-brand-deep">On the scanners' worklist under record number {{ e.pacsPatientId }}.</p>
            }
            @if (e.worklistStatus === 'FAILED') {
              <div class="flex flex-wrap items-center gap-2 text-sm border border-[#F0D2A8] bg-[#FDF2E3] rounded-field p-3">
                <span class="grow">{{ e.worklistError }}</span>
                @if (canPerform && (e.status === 'SCHEDULED' || e.status === 'ARRIVED')) {
                  <button type="button" (click)="resend(e)" [disabled]="busy()"
                          class="min-h-[32px] px-3 rounded-field border border-line bg-white text-xs font-bold disabled:opacity-50">Send to the worklist again</button>
                }
              </div>
            }

            <!-- Booking -->
            @if (canPerform && (e.status === 'REQUESTED' || e.status === 'SCHEDULED')) {
              <form (ngSubmit)="book(e)" class="flex flex-col gap-3 border-t border-line pt-4" aria-label="Book">
                <h3 class="text-sm font-bold">{{ e.status === 'SCHEDULED' ? 'Change the booking' : 'Book the exam' }}</h3>
                <div class="flex flex-wrap gap-3">
                  <label class="flex flex-col gap-1">
                    <span class="text-xs text-slate">Date</span>
                    <input type="date" [(ngModel)]="bookDate" name="bookDate" class="min-h-[36px] px-2 border border-line rounded-field text-sm" />
                  </label>
                  <label class="flex flex-col gap-1">
                    <span class="text-xs text-slate">Time (branch time)</span>
                    <input type="time" [(ngModel)]="bookTime" name="bookTime" class="min-h-[36px] px-2 border border-line rounded-field text-sm" />
                  </label>
                  <label class="flex flex-col gap-1 grow">
                    <span class="text-xs text-slate">Room</span>
                    <input [(ngModel)]="room" name="room" maxlength="60" placeholder="CT room 1"
                           class="min-h-[36px] px-3 border border-line rounded-field text-sm" />
                  </label>
                  <label class="flex flex-col gap-1">
                    <span class="text-xs text-slate">Scanner AE title (optional)</span>
                    <input [(ngModel)]="stationAet" name="stationAet" maxlength="16" placeholder="CT1" autocomplete="off"
                           (ngModelChange)="stationAet = $event.toUpperCase()"
                           class="min-h-[36px] w-40 px-3 border border-line rounded-field text-sm font-mono" />
                  </label>
                </div>
                <button type="submit" [disabled]="busy() || !bookDate || !bookTime || !room.trim()"
                        class="self-start min-h-[40px] px-4 rounded-control bg-brand text-white text-sm font-bold disabled:opacity-50">
                  {{ e.status === 'SCHEDULED' ? 'Save the new booking' : 'Book' }}
                </button>
              </form>
            }

            <!-- Arrival: identity checked against the record -->
            @if (canPerform && e.status === 'SCHEDULED') {
              <form (ngSubmit)="arrive(e)" class="flex flex-col gap-2 border-t border-line pt-4" aria-label="Arrival">
                <h3 class="text-sm font-bold">Patient arrival</h3>
                <p class="text-sm">
                  Check with the patient: <strong>{{ patientName(e.patientId) }}</strong>,
                  born {{ patient(e)?.dateOfBirth || 'unknown' }}, record number {{ patient(e)?.medicalRecordNumber || 'none' }}.
                </p>
                <label class="flex items-center gap-2 text-sm">
                  <input type="checkbox" [(ngModel)]="identityChecked" name="identityChecked" />
                  I have checked the patient's identity against the record
                </label>
                <button type="submit" [disabled]="busy() || !identityChecked"
                        class="self-start min-h-[40px] px-4 rounded-control bg-brand text-white text-sm font-bold disabled:opacity-50">Mark as arrived</button>
              </form>
            }

            @if (canPerform && e.status === 'ARRIVED') {
              <button type="button" (click)="start(e)" [disabled]="busy()"
                      class="self-start min-h-[40px] px-4 rounded-control bg-brand text-white text-sm font-bold disabled:opacity-50">Start the scan</button>
            }

            <!-- Contrast -->
            @if (e.contrast.length) {
              <ul class="text-sm flex flex-col gap-1" aria-label="Contrast">
                @for (c of e.contrast; track c.id) {
                  <li [class.text-critical]="c.reaction !== 'NONE'">
                    <span class="font-semibold">{{ c.agent }}</span> {{ c.dose }} {{ c.unit }} {{ c.route }}, {{ when(c.givenAt) }}
                    · {{ reactionText[c.reaction] }}{{ c.reactionNotes ? ': ' + c.reactionNotes : '' }}
                    <span class="text-mute">· {{ c.recordedByName }}</span>
                  </li>
                }
              </ul>
            }
            @if (canPerform && e.contrastPolicy !== 'NONE' && (e.status === 'ARRIVED' || e.status === 'IN_PROGRESS')) {
              <form (ngSubmit)="saveContrast(e)" class="flex flex-col gap-3 border-t border-line pt-4" aria-label="Record contrast">
                <h3 class="text-sm font-bold">Record contrast given</h3>
                <div class="flex flex-wrap gap-3">
                  <label class="flex flex-col gap-1 grow">
                    <span class="text-xs text-slate">Agent</span>
                    <input [(ngModel)]="contrast.agent" name="agent" maxlength="120" class="min-h-[36px] px-3 border border-line rounded-field text-sm" />
                  </label>
                  <label class="flex flex-col gap-1">
                    <span class="text-xs text-slate">Dose</span>
                    <input [(ngModel)]="contrast.dose" name="dose" inputmode="decimal" class="min-h-[36px] w-24 px-3 border border-line rounded-field text-sm tabular-nums" />
                  </label>
                  <label class="flex flex-col gap-1">
                    <span class="text-xs text-slate">Unit</span>
                    <input [(ngModel)]="contrast.unit" name="unit" maxlength="20" class="min-h-[36px] w-20 px-3 border border-line rounded-field text-sm" />
                  </label>
                  <label class="flex flex-col gap-1">
                    <span class="text-xs text-slate">Route</span>
                    <select [(ngModel)]="contrast.route" name="route" class="min-h-[36px] px-2 border border-line rounded-field text-sm bg-white">
                      <option value="IV">Intravenous</option><option value="ORAL">Oral</option><option value="RECTAL">Rectal</option>
                      <option value="INTRA_ARTERIAL">Intra-arterial</option><option value="OTHER">Other</option>
                    </select>
                  </label>
                  <label class="flex flex-col gap-1">
                    <span class="text-xs text-slate">Reaction</span>
                    <select [(ngModel)]="contrast.reaction" name="reaction" class="min-h-[36px] px-2 border border-line rounded-field text-sm bg-white">
                      <option value="NONE">None</option><option value="MILD">Mild</option><option value="MODERATE">Moderate</option><option value="SEVERE">Severe</option>
                    </select>
                  </label>
                </div>
                @if (contrast.reaction !== 'NONE') {
                  <label class="flex flex-col gap-1">
                    <span class="text-xs text-slate">The reaction, and what was done</span>
                    <textarea [(ngModel)]="reactionNotes" name="reactionNotes" maxlength="1000" rows="2"
                              class="px-3 py-2 border border-line rounded-field text-sm"></textarea>
                  </label>
                }
                <button type="submit" [disabled]="busy() || !contrastComplete()"
                        class="self-start min-h-[36px] px-4 rounded-control border border-brand text-brand-deep text-xs font-bold disabled:opacity-50">Record contrast</button>
              </form>
            }

            @if (canPerform && e.status === 'IN_PROGRESS') {
              <button type="button" (click)="complete(e)" [disabled]="busy()"
                      class="self-start min-h-[40px] px-4 rounded-control bg-brand text-white text-sm font-bold disabled:opacity-50">Scan completed</button>
            }

            <!-- Images, in the PACS -->
            @if (scanned(e)) {
              <div class="flex flex-col gap-2 border-t border-line pt-4" aria-label="Images">
                <h3 class="text-sm font-bold">Images</h3>
                @if (!e.pacsConnected) {
                  <p class="text-sm text-slate">No PACS is connected to Selam here, so images are not linked to this exam.</p>
                } @else {
                  @if (e.studyInstanceUid) {
                    <p class="text-sm">{{ e.seriesCount }} {{ e.seriesCount === 1 ? 'series' : 'series' }}, {{ e.imageCount }} {{ e.imageCount === 1 ? 'image' : 'images' }} in the PACS.</p>
                  } @else if (!e.imageIssue) {
                    <p class="text-sm text-slate">No images found yet{{ e.imagesCheckedAt ? ' (looked ' + when(e.imagesCheckedAt) + ')' : '' }}.</p>
                  }
                  @if (e.imageIssue) {
                    <p role="alert" class="text-sm text-critical bg-[#FBEAE9] border border-[#F0C9C6] rounded-field px-3 py-2">{{ e.imageIssue }}</p>
                  }
                  <div class="flex flex-wrap items-center gap-2">
                    <button type="button" (click)="lookForImages(e)" [disabled]="busy()"
                            class="min-h-[36px] px-4 rounded-control border border-line text-xs font-bold disabled:opacity-50">Look for images</button>
                    @if (e.viewerUrl) {
                      <a [href]="e.viewerUrl" target="_blank" rel="noopener noreferrer"
                         class="min-h-[36px] inline-flex items-center px-4 rounded-control bg-brand text-white text-xs font-bold">Open the images in the viewer</a>
                    }
                  </div>
                }
              </div>
            }

            <!-- The report -->
            @if (signed(e); as r) {
              <article class="flex flex-col gap-2 border-t border-line pt-4" aria-label="Report">
                <h3 class="text-sm font-bold">Report, signed by {{ r.authorName }} {{ when(r.signedAt) }}</h3>
                @if (r.findings) { <p class="text-sm whitespace-pre-line"><span class="font-semibold">Findings.</span> {{ r.findings }}</p> }
                <p class="text-sm whitespace-pre-line"><span class="font-semibold">Impression.</span> {{ r.impression }}</p>
                @for (a of extra(e); track a.id) {
                  <p class="text-sm whitespace-pre-line border-l-2 border-brand pl-3"><span class="font-semibold">Addendum, {{ a.authorName }} {{ when(a.signedAt) }}.</span> {{ a.impression }}</p>
                }
              </article>
            }
            @if (canReport && e.status === 'COMPLETED') {
              <form (ngSubmit)="saveDraft(e)" class="flex flex-col gap-3 border-t border-line pt-4" aria-label="Write the report">
                <h3 class="text-sm font-bold">Report</h3>
                <label class="flex flex-col gap-1">
                  <span class="text-xs text-slate">Findings</span>
                  <textarea [(ngModel)]="findings" name="findings" maxlength="20000" rows="7" class="px-3 py-2 border border-line rounded-field text-sm"></textarea>
                </label>
                <label class="flex flex-col gap-1">
                  <span class="text-xs text-slate">Impression</span>
                  <textarea [(ngModel)]="impression" name="impression" maxlength="5000" rows="3" class="px-3 py-2 border border-line rounded-field text-sm"></textarea>
                </label>
                <div class="flex flex-wrap items-center gap-2">
                  <button type="submit" [disabled]="busy() || !impression.trim() || !changed(e)"
                          class="min-h-[40px] px-4 rounded-control border border-brand text-brand-deep text-sm font-bold disabled:opacity-50">Save draft</button>
                  <button type="button" (click)="sign(e)" [disabled]="busy() || !draftOf(e) || changed(e) || (e.pacsConnected && !e.studyInstanceUid)"
                          class="min-h-[40px] px-4 rounded-control bg-brand text-white text-sm font-bold disabled:opacity-50">Sign the report</button>
                  @if (draftOf(e); as d) { <span class="text-xs text-slate">Draft saved {{ when(d.updatedAt) }}{{ changed(e) ? '; unsaved changes' : '' }}</span> }
                </div>
                @if (e.pacsConnected && !e.studyInstanceUid) { <p class="text-xs text-slate">A report is signed once the images are attached.</p> }
                <p class="text-xs text-slate">A signed report cannot be changed; later corrections are added as addenda.</p>
              </form>
            }
            @if (canReport && e.status === 'REPORTED') {
              <form (ngSubmit)="addAddendum(e)" class="flex flex-col gap-2 border-t border-line pt-4" aria-label="Addendum">
                <label class="flex flex-col gap-1">
                  <span class="text-xs text-slate">Addendum (signed when added; the doctor is asked to look again)</span>
                  <textarea [(ngModel)]="addendumText" name="addendum" maxlength="5000" rows="3" class="px-3 py-2 border border-line rounded-field text-sm"></textarea>
                </label>
                <button type="submit" [disabled]="busy() || !addendumText.trim()"
                        class="self-start min-h-[36px] px-4 rounded-control border border-line text-xs font-bold disabled:opacity-50">Sign the addendum</button>
              </form>
            }

            <!-- Cancelling -->
            @if (canPerform && ['REQUESTED', 'SCHEDULED', 'ARRIVED'].includes(e.status)) {
              <form (ngSubmit)="cancel(e)" class="flex flex-wrap items-end gap-2 border-t border-line pt-4">
                <label class="flex flex-col gap-1 grow">
                  <span class="text-xs text-slate">Cancel the exam, with the reason (at least 10 characters)</span>
                  <input [(ngModel)]="cancelReason" name="cancelReason" maxlength="500" class="min-h-[36px] px-3 border border-line rounded-field text-sm" />
                </label>
                <button type="submit" [disabled]="busy() || cancelReason.trim().length < 10"
                        class="min-h-[36px] px-4 rounded-control border border-line text-xs font-bold disabled:opacity-50">Cancel exam</button>
              </form>
            }
          </section>
        }
      </div>
    </div>
  `
})
export class RadiologyWorklistComponent implements OnInit {
  private readonly radiology = inject(RadiologyService);
  private readonly appointments = inject(AppointmentService);
  private readonly auth = inject(AuthService);
  private readonly directory = inject(FacilityDirectory);

  readonly canPerform = this.auth.hasPermission('imaging.perform');
  readonly canReport = this.auth.hasPermission('imaging.report');
  readonly canManage = this.auth.hasPermission('imaging.catalogue.manage');
  readonly stages = STAGES.filter((s) => s.permissions.some((p) => this.auth.hasPermission(p)));
  readonly statusText = STATUS_TEXT;
  readonly reactionText = REACTION_TEXT;

  /** A radiologist starts at the studies waiting for a report; a radiographer at the exams to book. */
  readonly stage = signal<Stage>(this.canReport ? 'to-report' : this.stages[0]?.key ?? 'requested');
  readonly rows = signal<WorklistRow[]>([]);
  readonly patients = signal<Map<string, PatientSummary>>(new Map());
  readonly selected = signal<Exam | null>(null);
  readonly busy = signal(false);
  readonly loading = signal(false);
  readonly error = signal<string | null>(null);
  private readonly zone = computed(() => {
    const id = this.auth.facilityId();
    return id ? this.directory.byId().get(id)?.timeZone : undefined;
  });

  bookDate = '';
  bookTime = '';
  room = '';
  stationAet = '';
  identityChecked = false;
  contrast: ContrastRequest = blankContrast();
  reactionNotes = '';
  findings = '';
  impression = '';
  addendumText = '';
  cancelReason = '';

  ngOnInit(): void {
    this.load();
  }

  setStage(stage: Stage): void {
    this.stage.set(stage);
    this.selected.set(null);
    this.load();
  }

  load(): void {
    this.loading.set(true);
    this.radiology.worklist(this.stage()).subscribe({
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
    this.radiology.exam(id).subscribe({ next: (e) => this.show(e), error: (err) => this.error.set(refusal(err)) });
  }

  book(e: Exam): void {
    const at = instantAt(this.bookDate, this.bookTime, this.zone());
    this.act(this.radiology.schedule(e.id, at, this.room.trim(), this.stationAet.trim() || null));
  }

  resend(e: Exam): void {
    this.act(this.radiology.resendWorklist(e.id));
  }

  arrive(e: Exam): void {
    this.act(this.radiology.arrive(e.id));
  }

  start(e: Exam): void {
    this.act(this.radiology.start(e.id));
  }

  saveContrast(e: Exam): void {
    const request = { ...this.contrast, dose: this.contrast.dose.trim().replace(',', '.'),
      reactionNotes: this.contrast.reaction === 'NONE' ? null : this.reactionNotes.trim() };
    this.act(this.radiology.recordContrast(e.id, request), () => { this.contrast = blankContrast(); this.reactionNotes = ''; });
  }

  complete(e: Exam): void {
    this.act(this.radiology.complete(e.id));
  }

  lookForImages(e: Exam): void {
    this.act(this.radiology.checkImages(e.id));
  }

  saveDraft(e: Exam): void {
    const current = draft(e);
    this.act(this.radiology.saveDraft(e.id, this.findings.trim() || null, this.impression.trim(), current?.version ?? null));
  }

  sign(e: Exam): void {
    const d = draft(e);
    if (d) this.act(this.radiology.sign(e.id, d.version));
  }

  addAddendum(e: Exam): void {
    this.act(this.radiology.addendum(e.id, this.addendumText.trim()), () => { this.addendumText = ''; });
  }

  cancel(e: Exam): void {
    this.act(this.radiology.cancel(e.id, this.cancelReason.trim()), () => { this.cancelReason = ''; });
  }

  /** The report form differs from the saved draft: it must be saved before it is signed, so what is signed is what was read. */
  changed(e: Exam): boolean {
    const d = draft(e);
    if (!d) return this.impression.trim() !== '' || this.findings.trim() !== '';
    return (d.findings ?? '') !== this.findings.trim() || d.impression !== this.impression.trim();
  }

  contrastComplete(): boolean {
    const c = this.contrast;
    return !!c.agent.trim() && /^\d+([.,]\d{1,2})?$/.test(c.dose.trim()) && Number(c.dose.replace(',', '.')) > 0
      && !!c.unit.trim() && (c.reaction === 'NONE' || !!this.reactionNotes.trim());
  }

  draftOf(e: Exam) { return draft(e); }
  signed(e: Exam) { return signedReport(e); }
  extra(e: Exam) { return addenda(e); }
  scanned(e: Exam): boolean { return ['IN_PROGRESS', 'COMPLETED', 'REPORTED'].includes(e.status); }
  finished(e: Exam): boolean { return ['COMPLETED', 'REPORTED', 'CANCELLED', 'REFUSED'].includes(e.status); }
  modality(code: string | null): string { return modalityName(code); }

  patient(e: Exam): PatientSummary | undefined {
    return this.patients().get(e.patientId);
  }

  patientName(id: string): string {
    const p = this.patients().get(id);
    return p?.fullName ?? (p?.restricted ? 'Restricted record' : 'Patient');
  }

  priorityStyle(priority: string): string {
    return PRIORITY_STYLE[priority] ?? '';
  }

  when(instant: string | null): string {
    return instant ? dayAndTime(instant, this.zone()) : '';
  }

  private act(request: Observable<Exam>, after?: () => void): void {
    this.busy.set(true);
    this.error.set(null);
    request.subscribe({
      next: (e) => { this.busy.set(false); this.show(e); after?.(); this.load(); },
      error: (err) => { this.busy.set(false); this.error.set(refusal(err)); }
    });
  }

  /** Shows an exam; the forms start from what is recorded, so a rebooking or a draft edits what is there. */
  private show(e: Exam): void {
    const changedExam = this.selected()?.id !== e.id;
    this.selected.set(e);
    this.lookUp([e.patientId]);
    if (changedExam) {
      const zone = this.zone();
      const at = e.scheduledAt ? wallClock(e.scheduledAt, zone) : { date: todayIn(zone), time: '' };
      this.bookDate = at.date;
      this.bookTime = at.time;
      this.room = e.room ?? '';
      this.stationAet = e.stationAet ?? '';
      this.identityChecked = false;
      this.contrast = blankContrast();
      this.reactionNotes = '';
      this.addendumText = '';
      this.cancelReason = '';
    }
    const d = draft(e);
    if (changedExam || d) {
      this.findings = d?.findings ?? '';
      this.impression = d?.impression ?? '';
    }
    if (e.status !== 'SCHEDULED') this.identityChecked = false;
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

function blankContrast(): ContrastRequest {
  return { agent: '', dose: '', unit: 'mL', route: 'IV', reaction: 'NONE', reactionNotes: null };
}
