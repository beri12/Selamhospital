import { CommonModule } from '@angular/common';
import { ChangeDetectionStrategy, Component, inject, Input, OnChanges, OnDestroy, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { AuthService } from '../../core/auth/auth.service';
import { dayAndTime } from '../appointments/appointment.models';
import { refusal } from '../appointments/appointment.service';
import {
  ClinicalOrder, FLAG_TEXT, LabOrder, LabTest, Priority, Result, STATUS_TEXT, flagStyle, rangeText
} from './laboratory.models';
import { LaboratoryService } from './laboratory.service';

/**
 * Laboratory tests in a consultation: the doctor orders from the laboratory's
 * own list, follows each order, reads the released results with their flags,
 * and records having seen them. Results the laboratory has not verified are
 * not shown here. An order reaches the laboratory a moment after it is
 * placed; until then it shows as being sent.
 */
@Component({
    changeDetection: ChangeDetectionStrategy.Eager,
    selector: 'selam-lab-orders',
    imports: [CommonModule, FormsModule],
    template: `
    <section class="bg-white border border-line rounded-card p-4 flex flex-col gap-3" aria-label="Laboratory">
      <h2 class="text-sm font-bold">Laboratory</h2>
      @if (error()) { <p role="alert" class="text-sm text-critical">{{ error() }}</p> }

      @if (sending().length === 0 && orders().length === 0) { <p class="text-sm text-slate">No tests ordered.</p> }
      <ul class="flex flex-col gap-3">
        @for (c of sending(); track c.id) {
          <li class="text-sm"><span class="font-semibold">{{ c.itemName }}</span> <span class="text-slate">· sending to the laboratory…</span></li>
        }
        @for (o of orders(); track o.id) {
          <li class="flex flex-col gap-1.5 text-sm" [attr.aria-label]="o.testName">
            <div class="flex flex-wrap items-baseline gap-2">
              <span class="font-semibold">{{ o.testName }}</span>
              @if (o.priority !== 'ROUTINE') { <span class="text-xs font-bold">{{ o.priority }}</span> }
              <span class="text-slate">· {{ statusText[o.status] }}{{ o.releasedAt ? ' ' + when(o.releasedAt) : '' }}</span>
              @if (o.amended) { <span class="text-xs font-bold text-[#8A4B00]">Amended</span> }
              @if (o.status === 'RELEASED' && o.pendingEntry) { <span class="text-xs text-slate">· an amendment is being checked</span> }
            </div>
            @if (o.refusedReason) { <p class="text-critical">{{ o.refusedReason }}</p> }
            @if (o.results.length) {
              <table class="w-full border-collapse">
                <tbody>
                  @for (r of o.results; track r.id) {
                    <tr class="border-t border-[#EEF3F5]">
                      <td class="py-1.5 pr-2">{{ r.analyteName }}</td>
                      <td class="py-1.5 pr-2 tabular-nums font-semibold">
                        {{ r.numericValue ?? r.textValue }} {{ r.unit }}
                        @if (r.flag && r.flag !== 'NORMAL') {
                          <span class="ml-1 text-xs px-1.5 py-0.5 rounded-full font-bold" [class]="flagStyle(r.flag)">{{ flagText[r.flag] }}</span>
                        }
                      </td>
                      <td class="py-1.5 text-xs text-slate">{{ range(r) }}</td>
                    </tr>
                    @if (r.amendmentReason) {
                      <tr><td colspan="3" class="pb-1.5 text-xs text-slate">Amended: {{ r.amendmentReason }}</td></tr>
                    }
                  }
                </tbody>
              </table>
              <div class="flex flex-wrap items-center gap-2 text-xs text-slate">
                @if (o.awaitingReview) {
                  @if (canOrder) {
                    <button type="button" (click)="review(o)" [disabled]="busy()"
                            class="min-h-[30px] px-3 rounded-field border border-brand text-brand-deep font-bold disabled:opacity-50">I have seen these results</button>
                  } @else {
                    <span>Not yet reviewed by a doctor</span>
                  }
                } @else if (o.reviewedByName) {
                  <span>Seen by {{ o.reviewedByName }} {{ when(o.reviewedAt) }}</span>
                }
              </div>
            }
          </li>
        }
      </ul>

      @if (open && canOrder) {
        <form (ngSubmit)="place()" class="flex flex-wrap items-end gap-3 border-t border-line pt-3">
          <label class="flex flex-col gap-1 grow">
            <span class="text-xs text-slate">Test</span>
            <select [(ngModel)]="testId" name="labTest" class="min-h-[36px] px-2 border border-line rounded-field text-sm bg-white">
              <option [ngValue]="null">Choose a test</option>
              @for (t of tests(); track t.id) { <option [ngValue]="t.id">{{ t.name }} ({{ t.specimenType }})</option> }
            </select>
          </label>
          <label class="flex flex-col gap-1">
            <span class="text-xs text-slate">Priority</span>
            <select [(ngModel)]="priority" name="labPriority" class="min-h-[36px] px-2 border border-line rounded-field text-sm bg-white">
              <option value="ROUTINE">Routine</option><option value="URGENT">Urgent</option><option value="STAT">Stat</option>
            </select>
          </label>
          <label class="flex flex-col gap-1 grow">
            <span class="text-xs text-slate">Note for the laboratory (optional)</span>
            <input [(ngModel)]="instructions" name="labNote" maxlength="500" class="min-h-[36px] px-3 border border-line rounded-field text-sm" />
          </label>
          <button type="submit" [disabled]="busy() || !testId"
                  class="min-h-[36px] px-4 rounded-control border border-line text-xs font-bold disabled:opacity-50">Order test</button>
        </form>
        @if (tests().length === 0) { <p class="text-xs text-slate">The laboratory has not listed any tests yet.</p> }
      }
    </section>
  `
})
export class LabOrdersPanelComponent implements OnChanges, OnDestroy {
  private readonly lab = inject(LaboratoryService);
  private readonly auth = inject(AuthService);

  @Input({ required: true }) encounterId!: string;
  /** The consultation is open, so tests can be ordered. */
  @Input() open = false;
  @Input() zone: string | undefined;

  readonly canOrder = this.auth.hasPermission('order.place');
  readonly statusText = STATUS_TEXT;
  readonly flagText = FLAG_TEXT;
  readonly flagStyle = flagStyle;
  readonly orders = signal<LabOrder[]>([]);
  readonly sending = signal<ClinicalOrder[]>([]);
  readonly tests = signal<LabTest[]>([]);
  readonly busy = signal(false);
  readonly error = signal<string | null>(null);

  testId: string | null = null;
  priority: Priority = 'ROUTINE';
  instructions = '';
  private loadedFor: string | null = null;
  private timer: ReturnType<typeof setTimeout> | null = null;
  private tries = 0;

  ngOnChanges(): void {
    if (this.encounterId && this.loadedFor !== this.encounterId) {
      this.loadedFor = this.encounterId;
      this.refresh();
      if (this.canOrder && this.tests().length === 0) {
        this.lab.tests(true).subscribe({ next: (t) => this.tests.set(t), error: () => undefined });
      }
    }
  }

  ngOnDestroy(): void {
    if (this.timer) clearTimeout(this.timer);
  }

  place(): void {
    const test = this.tests().find((t) => t.id === this.testId);
    if (!test) return;
    this.busy.set(true);
    this.error.set(null);
    this.lab.placeOrder(this.encounterId, test, this.priority, this.instructions.trim() || null).subscribe({
      next: () => {
        this.busy.set(false);
        this.testId = null;
        this.priority = 'ROUTINE';
        this.instructions = '';
        this.tries = 0;
        this.refresh();
      },
      error: (e) => { this.busy.set(false); this.error.set(refusal(e)); }
    });
  }

  review(o: LabOrder): void {
    this.busy.set(true);
    this.lab.review(o.id).subscribe({
      next: (updated) => { this.busy.set(false); this.orders.update((list) => list.map((x) => (x.id === updated.id ? updated : x))); },
      error: (e) => { this.busy.set(false); this.error.set(refusal(e)); }
    });
  }

  range(r: Result): string {
    return rangeText(r);
  }

  when(instant: string | null): string {
    return instant ? dayAndTime(instant, this.zone) : '';
  }

  /** Reads both sides; while an order has not reached the laboratory, looks again shortly, a few times. */
  private refresh(): void {
    const id = this.encounterId;
    this.lab.ofEncounter(id).subscribe({
      next: (orders) => {
        this.orders.set(orders);
        this.lab.clinicalOrders(id).subscribe({
          next: (clinical) => {
            const arrived = new Set(orders.map((o) => o.clinicalOrderId));
            const waiting = clinical.filter((c) => c.orderType === 'LABORATORY' && !arrived.has(c.id));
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
