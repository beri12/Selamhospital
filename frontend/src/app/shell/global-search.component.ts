import { HttpErrorResponse } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, ElementRef, computed, inject, signal, viewChild } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { Router } from '@angular/router';
import { Subject, catchError, debounceTime, map, of, switchMap } from 'rxjs';
import { AuthService } from '../core/auth/auth.service';
import { IconName, NAV, opens } from '../core/navigation';
import { WorkService } from '../core/work/work.service';
import { clockTime, words } from '../features/appointments/appointment.models';
import { TestHit } from '../features/laboratory/laboratory.models';
import { LaboratoryService } from '../features/laboratory/laboratory.service';
import { PatientCardService } from '../features/patients/patient-card.service';
import { PatientService } from '../features/reception/patient.service';
import { Patient } from '../shared/models/api.models';
import { IconComponent } from '../shared/components/icon.component';

interface Hit { key: string; icon: IconName; title: string; detail: string; path: string; params?: Record<string, string>; }

/** A number from a patient card. The server's check character decides whether it is a real one. */
const CARD = /^SLM-?[0-9A-Z]{4,}(-?[0-9A-Z]+)*$/i;

/**
 * One field for everything: patients from the patient service, the laboratory's tests, today's
 * appointments and the results waiting for this person, and the modules. A desk
 * scanner types a card number and presses Enter, so the same field opens a
 * scanned card; a misread number is refused by its check character, never
 * opened as someone else.
 */
@Component({
  changeDetection: ChangeDetectionStrategy.Eager,
  selector: 'selam-global-search',
  imports: [FormsModule, IconComponent],
  host: { class: 'block relative w-full', '(document:keydown)': 'shortcut($event)', '(focusout)': 'left($event)' },
  template: `
    <form role="search" (ngSubmit)="submit()" class="relative">
      <label class="sr-only" for="global-search">{{ readsPatients ? 'Search, or scan or type a card number' : 'Search' }}</label>
      <selam-icon name="search" [size]="17" class="absolute left-3.5 top-1/2 -translate-y-1/2 text-mute pointer-events-none" />
      <input #field id="global-search" name="search" type="text" autocomplete="off" spellcheck="false" role="combobox" aria-autocomplete="list"
             [attr.aria-expanded]="open()" aria-controls="search-results" [attr.aria-activedescendant]="open() && current() >= 0 ? 'hit-' + current() : null"
             [ngModel]="term()" (ngModelChange)="type($event)" (focus)="focus()" (keydown)="keys($event)"
             [placeholder]="readsPatients ? 'Search patients, tests, results or scan a card' : readsTests ? 'Search tests and modules' : 'Search'"
             class="w-full min-h-[42px] pl-10 pr-16 rounded-xl border border-line text-[13px] placeholder:text-mute hover:border-brand/40" />
      <kbd class="absolute right-3 top-1/2 -translate-y-1/2 px-1.5 py-0.5 rounded-md bg-canvas border border-line text-[10.5px] font-sans font-semibold text-mute hidden sm:block"
           aria-hidden="true">{{ mac ? '⌘ K' : 'Ctrl K' }}</kbd>
    </form>

    @if (refused()) {
      <div role="alert" class="absolute top-full left-0 right-0 mt-2 z-40 bg-white border border-critical rounded-field px-3 py-2 text-xs font-semibold text-critical shadow-pop">
        {{ refused() }}
      </div>
    }

    @if (open()) {
      <div class="absolute top-full left-0 right-0 mt-2 z-40 bg-white border border-line rounded-card shadow-pop overflow-hidden">
        <ul id="search-results" role="listbox" aria-label="Search results" class="max-h-[420px] overflow-y-auto py-1.5">
          @for (g of groups(); track g.name) {
            @if (g.hits.length) {
              <li role="presentation" class="px-4 pt-2 pb-1 text-[11px] font-semibold uppercase tracking-wide text-mute">{{ g.name }}</li>
              @for (h of g.hits; track h.key) {
                <li role="option" [id]="'hit-' + indexOf(h)" [attr.aria-selected]="indexOf(h) === current()" tabindex="-1"
                    (mousedown)="$event.preventDefault()" (click)="go(h)" (mousemove)="active.set(indexOf(h))"
                    class="mx-1.5 px-2.5 py-2 rounded-control flex items-center gap-3 cursor-pointer"
                    [class.bg-brand-soft]="indexOf(h) === current()">
                  <span class="w-8 h-8 rounded-lg bg-brand-soft text-brand-deep flex items-center justify-center shrink-0"><selam-icon [name]="h.icon" [size]="16" /></span>
                  <span class="min-w-0 flex flex-col leading-tight">
                    <span class="text-[13px] font-semibold text-ink truncate">{{ h.title }}</span>
                    <span class="text-[11.5px] text-mute truncate">{{ h.detail }}</span>
                  </span>
                </li>
              }
            }
          }
        </ul>
        @if (searching()) {
          <p class="px-4 pb-3 text-xs text-mute">Searching patients…</p>
        } @else if (failed()) {
          <p class="px-4 pb-3 text-xs font-semibold text-critical">Patients could not be searched. Try again.</p>
        } @else if (hits().length === 0) {
          <p class="px-4 py-3 text-[13px] text-slate">Nothing matches "{{ term().trim() }}".</p>
        }
      </div>
    }
  `
})
export class GlobalSearchComponent {
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly patients = inject(PatientService);
  private readonly cards = inject(PatientCardService);
  private readonly work = inject(WorkService);
  private readonly lab = inject(LaboratoryService);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly field = viewChild.required<ElementRef<HTMLInputElement>>('field');
  private readonly terms = new Subject<string>();

  readonly readsPatients = this.auth.hasPermission('patient.read');
  readonly mac = /Mac|iPhone|iPad/.test(navigator.userAgent);
  readonly term = signal('');
  readonly focused = signal(false);
  readonly active = signal(-1);
  /** What Enter opens: the place moved to, or the first result. */
  readonly current = computed(() => Math.min(Math.max(this.active(), 0), this.hits().length - 1));
  readonly searching = signal(false);
  readonly failed = signal(false);
  readonly refused = signal<string | null>(null);
  private readonly found = signal<Patient[]>([]);
  private readonly tests = signal<TestHit[]>([]);
  readonly readsTests = ['order.place', 'encounter.document', 'lab.process', 'lab.verify', 'lab.catalogue.manage']
    .some((p) => this.auth.hasPermission(p));
  private busy = false;

  readonly open = computed(() => this.focused() && this.term().trim().length >= 2);

  readonly groups = computed<Array<{ name: string; hits: Hit[] }>>(() => {
    const q = this.term().trim().toLowerCase();
    if (q.length < 2) return [];
    const has = (...parts: Array<string | null | undefined>) => parts.some((p) => p?.toLowerCase().includes(q));
    const zone = this.work.zone();
    return [
      {
        name: 'Patients', hits: this.found().map((p) => ({
          key: `p-${p.id}`, icon: 'user' as const, title: p.fullName, path: `/patients/${p.id}`,
          detail: [mrn(p), words(p.sex), p.ageYears != null ? `${p.ageYears} y` : null].filter(Boolean).join(' · ')
        }))
      },
      {
        name: 'Laboratory tests', hits: this.tests().slice(0, 5).map((t) => ({
          key: `t-${t.id}`, icon: 'flask' as const, title: t.name, path: '/laboratory/examinations', params: { q: t.code },
          detail: [t.department, t.specimenType, t.container].filter(Boolean).join(' · ')
        }))
      },
      {
        name: "Today's appointments", hits: (this.work.appointments.value() ?? [])
          .filter((a) => has(this.work.nameOf(a.patientId), a.doctorName, a.ticketNumber)).slice(0, 5).map((a) => ({
            key: `a-${a.id}`, icon: 'calendar' as const, title: `${clockTime(a.start, zone)} · ${this.work.nameOf(a.patientId)}`,
            detail: `${a.doctorName} · ${a.departmentName} · ${words(a.status)}`,
            path: this.work.ownList() ? (this.readsPatients ? `/patients/${a.patientId}` : '/queue') : '/appointments'
          }))
      },
      {
        name: 'Results to review', hits: (this.work.labReview.value() ?? [])
          .filter((r) => has(this.work.nameOf(r.patientId), r.testName)).slice(0, 5).map((r) => ({
            key: `r-${r.id}`, icon: 'flask' as const, title: r.testName,
            detail: this.work.nameOf(r.patientId) + (r.critical ? ' · critical value' : ''), path: `/consultation/${r.encounterId}`
          }))
      },
      {
        name: 'Modules', hits: NAV.filter((n) => opens(n, this.auth) && has(n.label, n.description)).slice(0, 4)
          .map((n) => ({ key: `m-${n.path}`, icon: n.icon, title: n.label, detail: n.description, path: n.path }))
      }
    ];
  });

  readonly hits = computed(() => this.groups().flatMap((g) => g.hits));

  constructor() {
    this.terms.pipe(
      debounceTime(250),
      switchMap((term) => term.length < 2 || !this.readsPatients || CARD.test(term) ? of({ patients: [], failed: false })
        : this.work.quietly(this.patients.search(term, 0, 6)).pipe(
          map((page) => ({ patients: page.items, failed: false })), catchError(() => of({ patients: [], failed: true })))),
      takeUntilDestroyed()
    ).subscribe((r) => {
      this.found.set(r.patients);
      this.failed.set(r.failed);
      this.searching.set(false);
      // Someone already moving through the list keeps their place in it.
      if (this.active() <= 0) this.active.set(this.hits().length ? 0 : -1);
    });
    // Tests are searched beside the patients, so neither waits for the other.
    this.terms.pipe(
      debounceTime(250),
      switchMap((term) => term.length < 2 || !this.readsTests || CARD.test(term) ? of([])
        : this.work.quietly(this.lab.searchTests(term, null)).pipe(map((r) => r.tests), catchError(() => of([])))),
      takeUntilDestroyed()
    ).subscribe((tests) => {
      this.tests.set(tests);
      if (this.active() <= 0) this.active.set(this.hits().length ? 0 : -1);
    });
  }

  type(value: string): void {
    this.term.set(value);
    this.refused.set(null);
    this.found.set([]);
    this.tests.set([]);
    this.focused.set(true);
    this.active.set(this.hits().length ? 0 : -1);
    const term = value.trim();
    this.searching.set(term.length >= 2 && this.readsPatients && !CARD.test(term));
    this.terms.next(term);
  }

  focus(): void {
    this.focused.set(true);
  }

  left(event: FocusEvent): void {
    if (!this.host.nativeElement.contains(event.relatedTarget as Node | null)) this.focused.set(false);
  }

  shortcut(event: KeyboardEvent): void {
    if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === 'k') {
      event.preventDefault();
      this.field().nativeElement.focus();
      this.field().nativeElement.select();
    }
  }

  keys(event: KeyboardEvent): void {
    const count = this.hits().length;
    if (event.key === 'Escape') {
      this.focused.set(false);
      this.refused.set(null);
    } else if ((event.key === 'ArrowDown' || event.key === 'ArrowUp') && count) {
      event.preventDefault();
      this.focused.set(true);
      const step = event.key === 'ArrowDown' ? 1 : -1;
      this.active.set((this.active() + step + count) % count);
    }
  }

  indexOf(hit: Hit): number {
    return this.hits().indexOf(hit);
  }

  submit(): void {
    const term = this.term().trim();
    if (term.length < 2) return;
    if (this.readsPatients && CARD.test(term)) {
      this.openCard(term);
      return;
    }
    // A result can arrive after the typing, from a list loaded meanwhile. The first one shown is the one Enter opens.
    const hit = this.hits()[this.current()];
    if (hit) this.go(hit);
    else if (this.readsPatients) {
      this.reset();
      this.router.navigate(['/patients'], { queryParams: { term } });
    }
  }

  go(hit: Hit): void {
    this.reset();
    this.router.navigate([hit.path], { queryParams: hit.params });
  }

  private openCard(scanned: string): void {
    if (this.busy) return;
    this.busy = true;
    this.focused.set(false);
    this.cards.lookup(scanned).subscribe({
      next: (found) => {
        this.busy = false;
        this.reset();
        this.router.navigate(['/patients', found.id], { queryParams: found.mergedFromId ? { mergedFrom: found.mergedFromId } : {} });
      },
      error: (e: HttpErrorResponse) => {
        this.busy = false;
        this.refused.set(e.status === 0 ? 'The server cannot be reached.'
          : e.error?.error?.message ?? 'That card number could not be opened.');
        // Ready for the next scan: select what is there so it is replaced.
        setTimeout(() => this.field().nativeElement.select());
      }
    });
  }

  private reset(): void {
    this.term.set('');
    this.found.set([]);
    this.tests.set([]);
    this.refused.set(null);
    this.focused.set(false);
    this.terms.next('');
  }
}

function mrn(p: Patient): string | null {
  return p.identifiers.find((i) => i.type === 'MRN')?.value ?? null;
}
