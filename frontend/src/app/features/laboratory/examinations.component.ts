import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { AuthService } from '../../core/auth/auth.service';
import { TestSearchComponent } from './test-search.component';

/** The tests the laboratory offers, for anyone who orders, collects or performs them. */
@Component({
  changeDetection: ChangeDetectionStrategy.Eager,
  selector: 'selam-examinations',
  imports: [TestSearchComponent, RouterLink],
  template: `
    <div class="flex flex-col gap-4 max-w-4xl">
      <div class="flex flex-wrap items-end gap-3">
        <div class="mr-auto">
          <h1 class="font-display text-2xl font-bold">Laboratory tests</h1>
          <p class="text-sm text-slate">What each test needs and how long it takes. Tests are ordered from a consultation.</p>
        </div>
        @if (manages) { <a routerLink="/laboratory/tests" class="text-sm font-semibold underline">Change tests and ranges</a> }
      </div>
      @for (q of [start()]; track q) { <selam-test-search [start]="q" /> }
    </div>
  `
})
export class ExaminationsComponent {
  readonly manages = inject(AuthService).hasPermission('lab.catalogue.manage');
  readonly start = signal('');

  constructor() {
    inject(ActivatedRoute).queryParamMap.pipe(takeUntilDestroyed()).subscribe((p) => this.start.set(p.get('q') ?? ''));
  }
}
