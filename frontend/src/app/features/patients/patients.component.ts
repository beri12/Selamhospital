import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { catchError, of, switchMap, tap } from 'rxjs';
import { AuthService } from '../../core/auth/auth.service';
import { initials } from '../../core/navigation';
import { PageResponse, Patient } from '../../shared/models/api.models';
import { words } from '../appointments/appointment.models';
import { PatientService } from '../reception/patient.service';

/** Find a patient and open the record. The search and the page are in the address, so Back returns to them. */
@Component({
  changeDetection: ChangeDetectionStrategy.Eager,
  selector: 'selam-patients',
  imports: [FormsModule, RouterLink],
  template: `
    <div class="flex flex-col gap-5 max-w-6xl">
      <div class="flex flex-wrap items-center gap-3">
        <h1 class="text-2xl font-bold mr-auto">Patients</h1>
        @if (registers) {
          <a routerLink="/reception" class="min-h-[40px] px-4 rounded-control bg-brand text-white text-sm font-bold no-underline inline-flex items-center">Register a patient</a>
        }
      </div>
      <form (ngSubmit)="search()" class="bg-white border border-line rounded-card p-4 flex flex-wrap items-end gap-3">
        <label class="flex flex-col gap-1.5 flex-1 min-w-[240px]">
          <span class="text-xs font-semibold text-slate">Name, phone or MRN</span>
          <input [(ngModel)]="entry" name="term" autocomplete="off" class="min-h-[42px] px-3 border border-line rounded-field text-sm" />
        </label>
        <button type="submit" [disabled]="entry.trim().length < 2" class="min-h-[42px] px-5 rounded-control bg-brand text-white text-sm font-bold disabled:opacity-60">Find patients</button>
      </form>

      @if (failed()) {
        <p role="alert" class="text-sm text-critical bg-danger-soft border border-danger/30 rounded-field px-3 py-2">Patients could not be searched. Try again.</p>
      } @else if (loading()) {
        <p class="text-sm text-mute">Searching…</p>
      } @else if (page(); as p) {
        @if (p.items.length === 0) {
          <p class="text-sm text-slate bg-white border border-line rounded-card p-6">No registered patient matches "{{ term() }}".</p>
        } @else {
          <div class="bg-white border border-line rounded-card overflow-x-auto">
            <table class="w-full min-w-[640px] text-sm">
              <thead><tr class="text-left text-xs text-mute border-b border-line">
                <th class="py-2.5 px-4">Patient</th><th class="py-2.5 px-4">MRN</th><th class="py-2.5 px-4">Sex and age</th><th class="py-2.5 px-4">Phone</th><th class="py-2.5 px-4">Status</th>
              </tr></thead>
              <tbody>
                @for (r of p.items; track r.id) {
                  <tr class="border-b border-line last:border-0 hover:bg-canvas">
                    <td class="py-2.5 px-4"><a [routerLink]="['/patients', r.id]" class="flex items-center gap-3 font-semibold text-ink no-underline hover:underline">
                      <span class="w-9 h-9 rounded-full bg-teal-soft text-teal-deep text-xs font-bold flex items-center justify-center" aria-hidden="true">{{ letters(r.fullName) }}</span>{{ r.fullName }}</a></td>
                    <td class="py-2.5 px-4 tabular-nums">{{ mrn(r) }}</td>
                    <td class="py-2.5 px-4">{{ words(r.sex) }}{{ r.ageYears != null ? ', ' + r.ageYears + ' y' : '' }}</td>
                    <td class="py-2.5 px-4 tabular-nums">{{ r.phone ?? '' }}</td>
                    <td class="py-2.5 px-4">{{ words(r.status) }}</td>
                  </tr>
                }
              </tbody>
            </table>
          </div>
          <div class="flex items-center gap-3 text-sm text-slate">
            <span class="mr-auto">{{ p.totalItems }} {{ p.totalItems === 1 ? 'patient' : 'patients' }}</span>
            @if (p.totalPages > 1) {
              <button type="button" (click)="turn(p.page - 1)" [disabled]="p.page === 0" class="min-h-[36px] px-3 rounded-control border border-line bg-white font-semibold disabled:opacity-50">Previous</button>
              <span class="tabular-nums">Page {{ p.page + 1 }} of {{ p.totalPages }}</span>
              <button type="button" (click)="turn(p.page + 1)" [disabled]="p.page + 1 >= p.totalPages" class="min-h-[36px] px-3 rounded-control border border-line bg-white font-semibold disabled:opacity-50">Next</button>
            }
          </div>
        }
      } @else {
        <p class="text-sm text-slate">Type at least two characters of a name, a phone number or an MRN. To open a patient card, scan it into the search field at the top.</p>
      }
    </div>
  `
})
export class PatientsComponent {
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly patients = inject(PatientService);
  readonly registers = inject(AuthService).hasRole('RECEPTIONIST', 'HOSPITAL_ADMIN', 'BRANCH_ADMIN', 'ORG_ADMIN', 'SUPER_ADMIN');

  entry = '';
  readonly term = signal('');
  readonly page = signal<PageResponse<Patient> | null>(null);
  readonly loading = signal(false);
  readonly failed = signal(false);
  readonly words = words;
  readonly letters = initials;

  constructor() {
    this.route.queryParamMap.pipe(
      tap((q) => {
        this.entry = q.get('term') ?? '';
        this.term.set(this.entry.trim());
        this.failed.set(false);
        this.page.set(null);
        this.loading.set(this.term().length >= 2);
      }),
      switchMap((q) => this.term().length < 2 ? of(null)
        : this.patients.search(this.term(), Math.max(0, Number(q.get('page')) || 0)).pipe(catchError(() => {
          this.failed.set(true);
          return of(null);
        }))),
      takeUntilDestroyed()
    ).subscribe((page) => {
      this.page.set(page);
      this.loading.set(false);
    });
  }

  search(): void {
    if (this.entry.trim().length >= 2) this.router.navigate([], { relativeTo: this.route, queryParams: { term: this.entry.trim() } });
  }

  turn(page: number): void {
    this.router.navigate([], { relativeTo: this.route, queryParams: { term: this.term(), page } });
  }

  mrn(p: Patient): string {
    return p.identifiers.find((i) => i.type === 'MRN')?.value ?? 'None';
  }
}
