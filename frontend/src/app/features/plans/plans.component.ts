import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { RouterLink } from '@angular/router';
import { WorkService } from '../../core/work/work.service';
import { PlanSummary, reviewDue, reviewText } from './plan.models';

/** The active plans the signed-in doctor leads, those due for review first. */
@Component({
  changeDetection: ChangeDetectionStrategy.Eager,
  selector: 'selam-plans',
  imports: [RouterLink],
  template: `
    <div class="max-w-5xl flex flex-col gap-5">
      <div>
        <h1 class="font-display text-2xl font-bold">Treatment plans</h1>
        <p class="text-sm text-slate">Active plans you lead at this facility. Start one from a consultation or the patient's record.</p>
      </div>
      <section class="bg-white border border-line rounded-card p-5" aria-label="Plans you lead">
        @if (work.plans.failed()) { <p role="alert" class="text-sm font-semibold text-critical">Plans could not be loaded. <button type="button" class="underline" (click)="work.refreshPlans()">Try again</button></p> }
        @else if (work.plans.loading()) { <p class="text-sm text-mute">Loading…</p> }
        @for (p of rows(); track p.id) {
          <a [routerLink]="['/treatment-plans', p.id]" data-testid="plan" class="py-3 border-t border-line first-of-type:border-0 flex flex-wrap items-center gap-x-4 gap-y-1 text-sm no-underline text-ink hover:bg-canvas">
            <span class="font-semibold min-w-[180px]">{{ work.nameOf(p.patientId) }}</span>
            <span class="mr-auto">{{ p.problem }}</span>
            <span class="text-xs text-slate tabular-nums">{{ p.goalsMet }} of {{ p.goals }} goals met</span>
            <span class="text-xs font-bold px-2 py-1 rounded-md tabular-nums" [class]="due(p) ? 'bg-warning-soft text-caution' : 'bg-canvas text-slate'">{{ review(p) }}</span>
          </a>
        } @empty { @if (work.plans.value()) { <p class="text-sm text-slate">You lead no active plan here.</p> } }
      </section>
    </div>
  `
})
export class PlansComponent {
  readonly work = inject(WorkService);
  readonly rows = computed(() => this.work.plans.value() ?? []);

  constructor() {
    this.work.refreshPlans();
  }

  due(p: PlanSummary): boolean { return reviewDue(p, this.work.today()); }
  review(p: PlanSummary): string { return reviewText(p, this.work.today()); }
}
