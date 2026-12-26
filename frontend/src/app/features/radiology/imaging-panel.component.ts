import { CommonModule } from '@angular/common';
import { ChangeDetectionStrategy, Component, inject, Input, OnChanges, OnDestroy, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { AuthService } from '../../core/auth/auth.service';
import { dayAndTime } from '../appointments/appointment.models';
import { refusal } from '../appointments/appointment.service';
import { ClinicalOrder } from '../laboratory/laboratory.models';
import { Exam, Priority, Procedure, STATUS_TEXT, addenda, modalityName, signedReport } from './radiology.models';
import { RadiologyService } from './radiology.service';

/**
 * Imaging in a consultation: the doctor orders from radiology's own list,
 * with the clinical question, follows each exam, reads the signed report and
 * its addenda, and records having seen them. A report the radiologist has
 * not signed is not shown. An order reaches radiology a moment after it is
 * placed; until then it shows as being sent.
 */
@Component({
    changeDetection: ChangeDetectionStrategy.Eager,
    selector: 'selam-imaging-orders',
    imports: [CommonModule, FormsModule],
    template: `
    <section class="bg-white border border-line rounded-card p-4 flex flex-col gap-3" aria-label="Imaging">
      <h2 class="text-sm font-bold">Imaging</h2>
      @if (error()) { <p role="alert" class="text-sm text-critical">{{ error() }}</p> }

      @if (sending().length === 0 && exams().length === 0) { <p class="text-sm text-slate">No imaging ordered.</p> }
      <ul class="flex flex-col gap-3">
        @for (c of sending(); track c.id) {
          <li class="text-sm"><span class="font-semibold">{{ c.itemName }}</span> <span class="text-slate">· sending to radiology…</span></li>
        }
        @for (e of exams(); track e.id) {
          <li class="flex flex-col gap-1.5 text-sm" [attr.aria-label]="e.procedureName">
            <div class="flex flex-wrap items-baseline gap-2">
              <span class="font-semibold">{{ e.procedureName }}</span>
              @if (e.priority !== 'ROUTINE') { <span class="text-xs font-bold">{{ e.priority }}</span> }
              <span class="text-slate">· {{ statusText[e.status] }}{{ e.status === 'SCHEDULED' && e.scheduledAt ? ' for ' + when(e.scheduledAt) : '' }}</span>
            </div>
            @if (e.refusedReason) { <p class="text-critical">{{ e.refusedReason }}</p> }
            @if (e.cancelledReason) { <p class="text-slate">Cancelled: {{ e.cancelledReason }}</p> }
            @if (report(e); as r) {
              <div class="flex flex-col gap-1 border-l-2 border-brand pl-3">
                @if (r.findings) { <p class="whitespace-pre-line"><span class="font-semibold">Findings.</span> {{ r.findings }}</p> }
                <p class="whitespace-pre-line"><span class="font-semibold">Impression.</span> {{ r.impression }}</p>
                <p class="text-xs text-slate">Signed by {{ r.authorName }} {{ when(r.signedAt) }}</p>
                @for (a of extra(e); track a.id) {
                  <p class="whitespace-pre-line"><span class="font-semibold">Addendum, {{ a.authorName }} {{ when(a.signedAt) }}.</span> {{ a.impression }}</p>
                }
              </div>
              <div class="flex flex-wrap items-center gap-2 text-xs text-slate">
                @if (e.viewerUrl) {
                  <a [href]="e.viewerUrl" target="_blank" rel="noopener noreferrer" class="font-semibold underline">Open the images</a>
                }
                @if (e.awaitingReview) {
                  @if (canOrder) {
                    <button type="button" (click)="review(e)" [disabled]="busy()"
                            class="min-h-[30px] px-3 rounded-field border border-brand text-brand-deep font-bold disabled:opacity-50">I have read this report</button>
                  } @else {
                    <span>Not yet read by a doctor</span>
                  }
                } @else if (e.reviewedByName) {
                  <span>Read by {{ e.reviewedByName }} {{ when(e.reviewedAt) }}</span>
                }
              </div>
            }
          </li>
        }
      </ul>

      @if (open && canOrder) {
        <form (ngSubmit)="place()" class="flex flex-wrap items-end gap-3 border-t border-line pt-3">
          <label class="flex flex-col gap-1 grow">
            <span class="text-xs text-slate">Examination</span>
            <select [(ngModel)]="procedureId" name="imagingProcedure" class="min-h-[36px] px-2 border border-line rounded-field text-sm bg-white">
              <option [ngValue]="null">Choose an examination</option>
              @for (p of procedures(); track p.id) { <option [ngValue]="p.id">{{ p.name }} ({{ modality(p.modality) }})</option> }
            </select>
          </label>
          <label class="flex flex-col gap-1">
            <span class="text-xs text-slate">Priority</span>
            <select [(ngModel)]="priority" name="imagingPriority" class="min-h-[36px] px-2 border border-line rounded-field text-sm bg-white">
              <option value="ROUTINE">Routine</option><option value="URGENT">Urgent</option><option value="STAT">Stat</option>
            </select>
          </label>
          <label class="flex flex-col gap-1 basis-full">
            <span class="text-xs text-slate">Clinical question for the radiologist</span>
            <input [(ngModel)]="question" name="imagingQuestion" maxlength="500" placeholder="What should the examination answer?"
                   class="min-h-[36px] px-3 border border-line rounded-field text-sm" />
          </label>
          <button type="submit" [disabled]="busy() || !procedureId || !question.trim()"
                  class="min-h-[36px] px-4 rounded-control border border-line text-xs font-bold disabled:opacity-50">Order examination</button>
        </form>
        @if (selectedPreparation(); as prep) { <p class="text-xs text-slate">Preparation: {{ prep }}</p> }
        @if (procedures().length === 0) { <p class="text-xs text-slate">Radiology has not listed any examinations yet.</p> }
      }
    </section>
  `
})
export class ImagingPanelComponent implements OnChanges, OnDestroy {
  private readonly radiology = inject(RadiologyService);
  private readonly auth = inject(AuthService);

  @Input({ required: true }) encounterId!: string;
  /** The consultation is open, so examinations can be ordered. */
  @Input() open = false;
  @Input() zone: string | undefined;

  readonly canOrder = this.auth.hasPermission('order.place');
  readonly statusText = STATUS_TEXT;
  readonly exams = signal<Exam[]>([]);
  readonly sending = signal<ClinicalOrder[]>([]);
  readonly procedures = signal<Procedure[]>([]);
  readonly busy = signal(false);
  readonly error = signal<string | null>(null);

  procedureId: string | null = null;
  priority: Priority = 'ROUTINE';
  question = '';
  private loadedFor: string | null = null;
  private timer: ReturnType<typeof setTimeout> | null = null;
  private tries = 0;

  ngOnChanges(): void {
    if (this.encounterId && this.loadedFor !== this.encounterId) {
      this.loadedFor = this.encounterId;
      this.refresh();
      if (this.canOrder && this.procedures().length === 0) {
        this.radiology.procedures(true).subscribe({ next: (p) => this.procedures.set(p), error: () => undefined });
      }
    }
  }

  ngOnDestroy(): void {
    if (this.timer) clearTimeout(this.timer);
  }

  place(): void {
    const procedure = this.procedures().find((p) => p.id === this.procedureId);
    if (!procedure) return;
    this.busy.set(true);
    this.error.set(null);
    this.radiology.placeOrder(this.encounterId, procedure, this.priority, this.question.trim()).subscribe({
      next: () => {
        this.busy.set(false);
        this.procedureId = null;
        this.priority = 'ROUTINE';
        this.question = '';
        this.tries = 0;
        this.refresh();
      },
      error: (e) => { this.busy.set(false); this.error.set(refusal(e)); }
    });
  }

  review(e: Exam): void {
    this.busy.set(true);
    this.radiology.review(e.id).subscribe({
      next: (updated) => { this.busy.set(false); this.exams.update((list) => list.map((x) => (x.id === updated.id ? updated : x))); },
      error: (err) => { this.busy.set(false); this.error.set(refusal(err)); }
    });
  }

  selectedPreparation(): string | null {
    return this.procedures().find((p) => p.id === this.procedureId)?.preparation ?? null;
  }

  report(e: Exam) { return signedReport(e); }
  extra(e: Exam) { return addenda(e); }
  modality(code: string): string { return modalityName(code); }

  when(instant: string | null): string {
    return instant ? dayAndTime(instant, this.zone) : '';
  }

  /** Reads both sides; while an order has not reached radiology, looks again shortly, a few times. */
  private refresh(): void {
    const id = this.encounterId;
    this.radiology.ofEncounter(id).subscribe({
      next: (exams) => {
        this.exams.set(exams);
        this.radiology.clinicalOrders(id).subscribe({
          next: (clinical) => {
            const arrived = new Set(exams.map((e) => e.clinicalOrderId));
            const waiting = clinical.filter((c) => c.orderType === 'IMAGING' && !arrived.has(c.id));
            this.sending.set(waiting);
            if (waiting.length && this.tries++ < 10) {
              this.timer = setTimeout(() => this.refresh(), 2000);
            }
          },
          error: () => undefined
        });
      },
      error: (e) => this.error.set(refusal(e))
    });
  }
}
