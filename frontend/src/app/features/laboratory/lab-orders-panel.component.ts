import { CommonModule } from '@angular/common';
import { ChangeDetectionStrategy, Component, inject, Input, OnChanges, OnDestroy, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { AuthService } from '../../core/auth/auth.service';
import { dayAndTime } from '../appointments/appointment.models';
import { refusal } from '../appointments/appointment.service';
import {
  ClinicalOrder, FLAG_TEXT, LabOrder, PROBLEM_TEXT, Priority, Result, STATUS_TEXT, TestHit, covers, flagStyle, rangeText
} from './laboratory.models';
import { LaboratoryService } from './laboratory.service';
import { TestSearchComponent } from './test-search.component';

/**
 * Laboratory tests in a consultation: the doctor searches the
 * laboratory's own list and orders several tests in one request, follows each order, reads the released results with their flags,
 * and records having seen them. Results the laboratory has not verified are
 * not shown here. An order reaches the laboratory a moment after it is
 * placed; until then it shows as being sent.
 */
@Component({
    changeDetection: ChangeDetectionStrategy.Eager,
    selector: 'selam-lab-orders',
    imports: [CommonModule, FormsModule, TestSearchComponent],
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
              @if (o.amended) { <span class="text-xs font-bold text-caution">Amended</span> }
              @if (o.status === 'RELEASED' && o.pendingEntry) { <span class="text-xs text-slate">· an amendment is being checked</span> }
            </div>
            @if (o.clinicalIndication) { <p class="text-xs text-slate">For: {{ o.clinicalIndication }}</p> }
            @if (o.refusedReason) { <p class="text-critical">{{ o.refusedReason }}</p> }
            @if (o.status === 'AWAITING_COLLECTION') {
              @if (rejected(o); as why) { <p class="text-xs font-semibold text-caution">The specimen was rejected and will be collected again: {{ why }}</p> }
              @if (o.collectionProblems.at(-1); as p) {
                <p class="text-xs font-semibold text-caution">Not collected {{ when(p.recordedAt) }}: {{ problemText[p.reason] }}{{ p.note ? '. ' + p.note : '' }}</p>
              }
            }
            @if (o.results.length) {
              <table class="w-full border-collapse">
                <tbody>
                  @for (r of o.results; track r.id) {
                    <tr class="border-t border-line">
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
        <div class="flex flex-col gap-3 border-t border-line pt-3">
          @if (!choosing()) {
            <button type="button" (click)="choosing.set(true)" class="self-start min-h-[36px] px-4 rounded-control border border-line text-xs font-bold">Order tests</button>
          } @else {
            <h3 class="text-sm font-bold">Order tests</h3>
            <selam-test-search [adding]="true" maxHeight="340px" [note]="note" [addable]="addable" (added)="add($event)" />
            @if (chosen().length) {
              <form (ngSubmit)="place()" class="flex flex-col gap-3 border border-line rounded-field p-3" aria-label="Laboratory request">
                <h4 class="text-sm font-bold">In this request</h4>
                <ul class="flex flex-col gap-1.5" aria-label="Chosen tests">
                  @for (t of chosen(); track t.id) {
                    <li class="flex items-center gap-2 text-sm">
                      <span class="grow"><span class="font-semibold">{{ t.name }}</span>&ngsp;<span class="text-slate">· {{ t.container ?? t.specimenType }}</span></span>
                      <button type="button" (click)="drop(t)" [attr.aria-label]="'Remove ' + t.name" class="min-h-[30px] px-2 text-xs font-semibold underline">Remove</button>
                    </li>
                  }
                </ul>
                @if (swapped()) { <p role="status" class="text-xs text-slate">{{ swapped() }}</p> }
                <div class="flex flex-wrap items-end gap-3">
                  <label class="flex flex-col gap-1">
                    <span class="text-xs text-slate">Priority</span>
                    <select [(ngModel)]="priority" name="labPriority" class="min-h-[36px] px-2 border border-line rounded-field text-sm bg-white">
                      <option value="ROUTINE">Routine</option><option value="URGENT">Urgent</option><option value="STAT">Stat</option>
                    </select>
                  </label>
                  <label class="flex flex-col gap-1 grow basis-56">
                    <span class="text-xs text-slate">Clinical indication</span>
                    <input [(ngModel)]="indication" name="labIndication" maxlength="500" placeholder="Why the tests are needed"
                           class="min-h-[36px] px-3 border border-line rounded-field text-sm" />
                  </label>
                  <label class="flex flex-col gap-1 grow basis-56">
                    <span class="text-xs text-slate">Note for the laboratory (optional)</span>
                    <input [(ngModel)]="instructions" name="labNote" maxlength="500" class="min-h-[36px] px-3 border border-line rounded-field text-sm" />
                  </label>
                </div>
                <button type="submit" [disabled]="busy()" class="self-start min-h-[40px] px-4 rounded-control bg-brand text-white text-sm font-bold disabled:opacity-50">
                  {{ chosen().length === 1 ? 'Order test' : 'Order ' + chosen().length + ' tests' }}
                </button>
              </form>
            }
          }
        </div>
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
  readonly problemText = PROBLEM_TEXT;
  readonly flagText = FLAG_TEXT;
  readonly flagStyle = flagStyle;
  readonly orders = signal<LabOrder[]>([]);
  readonly sending = signal<ClinicalOrder[]>([]);
  readonly choosing = signal(false);
  readonly chosen = signal<TestHit[]>([]);
  /** Says which single tests a panel took the place of. */
  readonly swapped = signal<string | null>(null);
  readonly busy = signal(false);
  readonly error = signal<string | null>(null);

  priority: Priority = 'ROUTINE';
  indication = '';
  instructions = '';
  private loadedFor: string | null = null;
  private timer: ReturnType<typeof setTimeout> | null = null;
  private tries = 0;

  ngOnChanges(): void {
    if (this.encounterId && this.loadedFor !== this.encounterId) {
      this.loadedFor = this.encounterId;
      this.refresh();
      // Tests chosen for one patient must never be ordered for the next.
      this.clear();
    }
  }

  ngOnDestroy(): void {
    if (this.timer) clearTimeout(this.timer);
  }

  readonly note = (t: TestHit): string | null => {
    if (this.chosen().some((c) => c.id === t.id)) return 'In this request';
    const panel = this.chosen().find((c) => covers(c, t));
    if (panel) return `Already in this request, as part of ${panel.name}`;
    const earlier = this.orders().some((o) => o.testCode === t.code && o.status !== 'REFUSED') || this.sending().some((c) => c.itemCode === t.code);
    return earlier ? 'Already ordered in this consultation' : null;
  };

  readonly addable = (t: TestHit): boolean => !this.chosen().some((c) => c.id === t.id || covers(c, t));

  /** A panel takes the place of the single tests it already measures, so nothing is tested or charged twice. */
  add(t: TestHit): void {
    if (!this.addable(t)) return;
    const inside = this.chosen().filter((c) => covers(t, c));
    this.chosen.update((list) => [...list.filter((c) => !inside.includes(c)), t]);
    this.swapped.set(inside.length ? `${t.name} already measures ${inside.map((c) => c.name).join(', ')}, so ${inside.length === 1 ? 'it was' : 'they were'} taken off.` : null);
  }

  drop(t: TestHit): void {
    this.chosen.update((list) => list.filter((c) => c.id !== t.id));
    this.swapped.set(null);
  }

  place(): void {
    if (this.busy() || !this.chosen().length) return;
    this.busy.set(true);
    this.error.set(null);
    this.lab.placeOrders(this.encounterId, this.chosen(), this.priority, this.indication.trim() || null, this.instructions.trim() || null).subscribe({
      next: () => {
        this.busy.set(false);
        this.clear();
        this.tries = 0;
        this.refresh();
      },
      error: (e) => { this.busy.set(false); this.error.set(refusal(e)); }
    });
  }

  private clear(): void {
    this.choosing.set(false);
    this.chosen.set([]);
    this.swapped.set(null);
    this.priority = 'ROUTINE';
    this.indication = '';
    this.instructions = '';
  }

  review(o: LabOrder): void {
    this.busy.set(true);
    this.lab.review(o.id).subscribe({
      next: (updated) => { this.busy.set(false); this.orders.update((list) => list.map((x) => (x.id === updated.id ? updated : x))); },
      error: (e) => { this.busy.set(false); this.error.set(refusal(e)); }
    });
  }

  rejected(o: LabOrder): string | null {
    return o.samples.at(-1)?.rejectionReason ?? null;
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
