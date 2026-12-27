import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { RouterLink } from '@angular/router';
import { WorkService } from '../../core/work/work.service';
import { dayAndTime, words } from '../appointments/appointment.models';

/** A doctor's own consultations and the results that came back for them. */
@Component({
  changeDetection: ChangeDetectionStrategy.Eager,
  selector: 'selam-consultations',
  imports: [RouterLink],
  template: `
    <div class="flex flex-col gap-5 max-w-5xl">
      <h1 class="text-2xl font-bold">Consultations</h1>

      @if (work.labReview.on()) {
        <section class="bg-white border border-line rounded-card p-5" aria-labelledby="to-review">
          <h2 id="to-review" class="text-[15px] font-bold mb-2">Lab results to review</h2>
          @if (work.labReview.failed()) { <p role="alert" class="text-sm font-semibold text-critical">Results could not be loaded. <button type="button" class="underline" (click)="work.refresh()">Try again</button></p> }
          @else if (work.labReview.loading()) { <p class="text-sm text-mute">Loading…</p> }
          @for (r of work.labReview.value() ?? []; track r.id) {
            <a [routerLink]="['/consultation', r.encounterId]" class="py-2.5 border-t border-line first-of-type:border-0 flex flex-wrap items-center gap-x-4 gap-y-1 text-sm no-underline text-ink hover:bg-canvas">
              <span class="font-semibold min-w-[180px]">{{ work.nameOf(r.patientId) }}</span>
              <span class="mr-auto">{{ r.testName }}</span>
              @if (r.critical) { <span class="text-xs font-bold px-2 py-1 rounded-md bg-danger-soft text-critical">Critical value</span> }
              @else if (r.abnormal) { <span class="text-xs font-bold px-2 py-1 rounded-md bg-warning-soft text-caution">Outside the range</span> }
              <span class="text-xs text-mute tabular-nums">Released {{ when(r.releasedAt) }}</span>
            </a>
          } @empty { @if (work.labReview.value()) { <p class="text-sm text-slate">No result is waiting for your review.</p> } }
        </section>
      }

      <section class="bg-white border border-line rounded-card p-5" aria-labelledby="mine">
        <h2 id="mine" class="text-[15px] font-bold mb-2">Your latest consultations</h2>
        @if (work.consultations.failed()) { <p role="alert" class="text-sm font-semibold text-critical">Consultations could not be loaded. <button type="button" class="underline" (click)="work.refresh()">Try again</button></p> }
        @else if (work.consultations.loading()) { <p class="text-sm text-mute">Loading…</p> }
        @for (c of rows(); track c.id) {
          <a [routerLink]="['/consultation', c.id]" class="py-2.5 border-t border-line first-of-type:border-0 flex flex-wrap items-center gap-x-4 gap-y-1 text-sm no-underline text-ink hover:bg-canvas">
            <span class="font-semibold min-w-[180px]">{{ work.nameOf(c.patientId) }}</span>
            <span class="text-slate mr-auto">{{ words(c.encounterType) }}</span>
            <span class="text-xs text-mute tabular-nums">{{ when(c.startedAt) }}</span>
            <span class="text-xs font-bold px-2 py-1 rounded-md" [class]="c.status === 'SIGNED' ? 'bg-teal-soft text-teal-deep' : 'bg-warning-soft text-caution'">{{ c.status === 'SIGNED' ? 'Signed' : 'To sign' }}</span>
          </a>
        } @empty { @if (work.consultations.value()) { <p class="text-sm text-slate">You have not opened a consultation at this facility yet. Start one from the queue.</p> } }
        @if (rows().length >= 20) { <p class="mt-3 text-xs text-mute">The latest 20 are listed. Older ones are on the patient's own history.</p> }
      </section>
    </div>
  `
})
export class ConsultationsComponent {
  readonly work = inject(WorkService);
  readonly words = words;
  readonly rows = computed(() => this.work.consultations.value() ?? []);

  constructor() {
    this.work.refreshIfOlderThan(10);
  }

  when(instant: string): string {
    return dayAndTime(instant, this.work.zone());
  }
}
