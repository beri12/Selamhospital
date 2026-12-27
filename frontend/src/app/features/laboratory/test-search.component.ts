import { ChangeDetectionStrategy, Component, Input, OnInit, computed, inject, output, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { Subject, catchError, debounce, map, of, switchMap, tap, timer } from 'rxjs';
import { IconComponent } from '../../shared/components/icon.component';
import { refusal } from '../appointments/appointment.service';
import { TestHit, TestSearchResult, turnaround } from './laboratory.models';
import { LaboratoryService } from './laboratory.service';

/**
 * Finding a test the laboratory offers: by name, abbreviation, another name,
 * its code, what it measures or its specimen. Before anything is typed it
 * shows the person's favourites and the tests they order most. A misspelt
 * search is answered with the nearest names, and says so.
 */
@Component({
  changeDetection: ChangeDetectionStrategy.Eager,
  selector: 'selam-test-search',
  imports: [FormsModule, IconComponent],
  host: { class: 'flex flex-col gap-3' },
  template: `
    <div role="search" class="flex flex-wrap gap-2">
      <label class="relative grow basis-64">
        <span class="sr-only">Search tests</span>
        <selam-icon name="search" [size]="16" class="absolute left-3 top-1/2 -translate-y-1/2 text-mute pointer-events-none" />
        <input type="search" name="testSearch" autocomplete="off" spellcheck="false" maxlength="100" [ngModel]="words()" (ngModelChange)="type($event)"
               (keydown.enter)="$event.preventDefault()" placeholder="CBC, blood sugar, urine culture, 718-7"
               class="w-full min-h-[40px] pl-9 pr-3 border border-line rounded-field text-sm bg-white" />
      </label>
      <label>
        <span class="sr-only">Department</span>
        <select name="testDepartment" [ngModel]="department()" (ngModelChange)="choose($event)"
                class="min-h-[40px] px-2 border border-line rounded-field text-sm bg-white">
          <option [ngValue]="null">All departments</option>
          @for (d of departments(); track d) { <option [ngValue]="d">{{ d }}</option> }
        </select>
      </label>
    </div>

    @if (!words().trim() && recent().length) {
      <div class="flex flex-wrap items-center gap-1.5 text-xs">
        <span class="text-mute">Recent</span>
        @for (w of recent(); track w) {
          <button type="button" (click)="type(w)" class="min-h-[28px] px-2.5 rounded-full border border-line bg-white text-slate">{{ w }}</button>
        }
      </div>
    }

    @if (error()) { <p role="alert" class="text-sm text-critical">{{ error() }}</p> }
    <p role="status" class="text-xs text-slate">{{ heading() }}</p>

    <ul class="flex flex-col divide-y divide-line border border-line rounded-field bg-white overflow-y-auto" [style.max-height]="maxHeight"
        [class.hidden]="tests().length === 0" aria-label="Tests found">
      @for (t of tests(); track t.id) {
        <li class="flex gap-3 p-3" [attr.aria-label]="t.name">
          <span class="w-8 h-8 rounded-lg bg-brand-soft text-brand-deep flex items-center justify-center shrink-0"><selam-icon name="flask" [size]="16" /></span>
          <div class="min-w-0 grow flex flex-col gap-0.5">
            <div class="flex flex-wrap items-baseline gap-x-2">
              <span class="text-sm font-semibold">{{ t.name }}</span>
              <span class="text-xs font-mono text-mute">{{ t.code }}</span>
              @if (t.measures.length > 1) { <span class="text-xs text-mute">· measures {{ t.measures.length }}</span> }
            </div>
            @if (t.partOf) { <span class="text-xs text-slate">Also measured in {{ t.partOf }}</span> }
            @else if (t.matched) { <span class="text-xs text-slate">Found by "{{ t.matched }}"</span> }
            @if (t.description) { <span class="text-xs text-slate">{{ t.description }}</span> }
            <span class="text-xs text-slate">{{ t.department }} · {{ t.specimenType }}{{ t.container ? ' · ' + t.container : '' }} · result in about {{ turnaround(t.turnaroundMinutes) }}</span>
            @if (t.collectionInstructions) { <span class="text-xs text-slate">{{ t.collectionInstructions }}</span> }
            @if (note(t); as n) { <span class="text-xs font-semibold text-brand-deep">{{ n }}</span> }
          </div>
          <div class="flex flex-col items-end gap-1.5 shrink-0">
            @if (adding) {
              <button type="button" (click)="take(t)" [disabled]="!addable(t)" [attr.aria-label]="'Add ' + t.name"
                      class="min-h-[32px] px-3 rounded-field border border-brand text-brand-deep text-xs font-bold disabled:opacity-40">Add</button>
            }
            <button type="button" (click)="star(t)" [attr.aria-pressed]="t.favourite" [attr.aria-label]="'Favourite ' + t.name"
                    class="min-h-[32px] min-w-[32px] flex items-center justify-center rounded-field" [class]="t.favourite ? 'text-brand-deep' : 'text-mute'">
              <svg width="17" height="17" viewBox="0 0 24 24" [attr.fill]="t.favourite ? 'currentColor' : 'none'" stroke="currentColor" stroke-width="1.8" stroke-linejoin="round" aria-hidden="true">
                <path d="m12 3 2.8 5.7 6.2.9-4.5 4.4 1.1 6.2-5.6-3-5.6 3 1.1-6.2L3 9.6l6.2-.9z" />
              </svg>
            </button>
          </div>
        </li>
      }
    </ul>
  `
})
export class TestSearchComponent implements OnInit {
  private readonly lab = inject(LaboratoryService);
  private readonly asked = new Subject<{ wait: number }>();

  /** The words to begin with. */
  @Input() start = '';
  /** Shows a button to add a test to a request. */
  @Input() adding = false;
  @Input() maxHeight = 'none';
  /** What to say of a test, such as that it is in the request already. */
  @Input() note: (t: TestHit) => string | null = () => null;
  @Input() addable: (t: TestHit) => boolean = () => true;
  readonly added = output<TestHit>();

  readonly turnaround = turnaround;
  readonly words = signal('');
  readonly department = signal<string | null>(null);
  readonly departments = signal<string[]>([]);
  readonly recent = signal<string[]>([]);
  readonly loading = signal(true);
  readonly error = signal<string | null>(null);
  readonly result = signal<TestSearchResult | null>(null);
  readonly tests = computed(() => this.result()?.tests ?? []);

  readonly heading = computed(() => {
    const r = this.result();
    if (this.loading() || !r) return this.error() ? '' : 'Searching…';
    const n = r.tests.length;
    if (this.words().trim()) {
      if (!n) return `The laboratory offers no test like "${this.words().trim()}".`;
      return r.approximate ? 'Nothing matches exactly. These have similar names; check before choosing.' : `${n} ${n === 1 ? 'test' : 'tests'} found`;
    }
    if (this.department()) return `${n} ${n === 1 ? 'test' : 'tests'} in ${this.department()}`;
    if (!r.departments.length) return 'The laboratory has not listed any tests yet.';
    return n ? 'Your favourites and the tests you order most' : 'Type a name, or choose a department.';
  });

  constructor() {
    this.asked.pipe(
      debounce((a) => timer(a.wait)),
      switchMap(() => this.lab.searchTests(this.words().trim(), this.department()).pipe(
        map((r) => ({ r, e: null as string | null })), catchError((e) => of({ r: null, e: refusal(e) })))),
      tap(({ r, e }) => {
        this.loading.set(false);
        this.error.set(e);
        this.result.set(r);
        if (r) this.departments.set(r.departments);
      }),
      takeUntilDestroyed()
    ).subscribe();
  }

  ngOnInit(): void {
    this.words.set(this.start);
    this.recent.set(this.lab.recentSearches());
    this.ask(0);
  }

  type(words: string): void {
    this.words.set(words);
    this.ask(250);
  }

  choose(department: string | null): void {
    this.department.set(department);
    this.ask(0);
  }

  take(t: TestHit): void {
    this.remember();
    this.added.emit(t);
  }

  star(t: TestHit): void {
    const on = !t.favourite;
    this.lab.favourite(t.id, on).subscribe({
      next: () => {
        this.remember();
        this.result.update((r) => r && { ...r, tests: r.tests.map((x) => (x.id === t.id ? { ...x, favourite: on } : x)) });
      },
      error: (e) => this.error.set(refusal(e))
    });
  }

  /** A search that led somewhere is worth offering again; half a word is not. */
  private remember(): void {
    const words = this.words().trim();
    if (words.length < 2) return;
    this.lab.rememberSearch(words);
    this.recent.set(this.lab.recentSearches());
  }

  private ask(wait: number): void {
    this.loading.set(true);
    this.error.set(null);
    this.asked.next({ wait });
  }
}
