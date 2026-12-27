import { HttpClient, HttpContext, HttpParams } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Subscription, map } from 'rxjs';
import { environment } from '../../../environments/environment';
import { SHOWS_OWN_ERRORS } from '../../core/http/api.interceptor';
import { initials, roleName } from '../../core/navigation';
import { FacilityDirectory } from '../../core/organization/facility-directory.service';
import { ApiResponse, PageResponse } from '../../shared/models/api.models';
import { refusal } from '../appointments/appointment.service';
import { words } from '../appointments/appointment.models';

interface StaffMember {
  id: string; username: string; fullName: string; email: string | null; phone: string | null; status: string; locked: boolean;
  roles: string[]; facilityIds: string[]; lastLoginAt: string | null;
}

/** The people with accounts here, from the identity service, with their roles and branches. */
@Component({
  changeDetection: ChangeDetectionStrategy.Eager,
  selector: 'selam-staff',
  imports: [FormsModule],
  template: `
    <div class="flex flex-col gap-5 max-w-6xl">
      <h1 class="text-2xl font-bold">Staff</h1>
      <form (ngSubmit)="load(0)" class="bg-white border border-line rounded-card p-4 flex flex-wrap items-end gap-3">
        <label class="flex flex-col gap-1.5 flex-1 min-w-[240px]">
          <span class="text-xs font-semibold text-slate">Name or username</span>
          <input [(ngModel)]="term" name="term" autocomplete="off" class="min-h-[42px] px-3 border border-line rounded-field text-sm" />
        </label>
        <button type="submit" class="min-h-[42px] px-5 rounded-control bg-brand text-white text-sm font-bold">Find staff</button>
      </form>
      @if (error()) { <p role="alert" class="text-sm text-critical bg-danger-soft border border-danger/30 rounded-field px-3 py-2">{{ error() }}</p> }
      @if (loading()) { <p class="text-sm text-mute">Loading…</p> }
      @if (page(); as p) {
        <div class="bg-white border border-line rounded-card overflow-x-auto">
          <table class="w-full min-w-[760px] text-sm">
            <thead><tr class="text-left text-xs text-mute border-b border-line">
              <th class="py-2.5 px-4">Name</th><th class="py-2.5 px-4">Roles</th><th class="py-2.5 px-4">Branches</th><th class="py-2.5 px-4">Contact</th><th class="py-2.5 px-4">Account</th>
            </tr></thead>
            <tbody>
              @for (u of p.items; track u.id) {
                <tr class="border-b border-line last:border-0">
                  <td class="py-2.5 px-4"><span class="flex items-center gap-3">
                    <span class="w-9 h-9 rounded-full bg-brand-soft text-brand-deep text-xs font-bold flex items-center justify-center shrink-0" aria-hidden="true">{{ letters(u.fullName) }}</span>
                    <span class="flex flex-col leading-snug"><span class="font-semibold">{{ u.fullName }}</span><span class="text-xs text-mute">{{ u.username }}</span></span></span></td>
                  <td class="py-2.5 px-4">{{ roles(u) }}</td>
                  <td class="py-2.5 px-4">{{ branches(u) }}</td>
                  <td class="py-2.5 px-4">{{ u.phone ?? u.email ?? '' }}</td>
                  <td class="py-2.5 px-4"><span class="text-xs font-bold px-2 py-1 rounded-md" [class]="u.locked ? 'bg-danger-soft text-critical' : u.status === 'ACTIVE' ? 'bg-success-soft text-verified' : 'bg-warning-soft text-caution'">{{ u.locked ? 'Locked' : words(u.status) }}</span></td>
                </tr>
              } @empty { <tr><td colspan="5" class="py-6 px-4 text-slate">Nobody matches.</td></tr> }
            </tbody>
          </table>
        </div>
        <div class="flex items-center gap-3 text-sm text-slate">
          <span class="mr-auto">{{ p.totalItems }} {{ p.totalItems === 1 ? 'person' : 'people' }}</span>
          @if (p.totalPages > 1) {
            <button type="button" (click)="load(p.page - 1)" [disabled]="p.page === 0" class="min-h-[36px] px-3 rounded-control border border-line bg-white font-semibold disabled:opacity-50">Previous</button>
            <span class="tabular-nums">Page {{ p.page + 1 }} of {{ p.totalPages }}</span>
            <button type="button" (click)="load(p.page + 1)" [disabled]="p.page + 1 >= p.totalPages" class="min-h-[36px] px-3 rounded-control border border-line bg-white font-semibold disabled:opacity-50">Next</button>
          }
        </div>
      }
    </div>
  `
})
export class StaffComponent {
  private readonly http = inject(HttpClient);
  private readonly directory = inject(FacilityDirectory);
  private request?: Subscription;

  term = '';
  readonly page = signal<PageResponse<StaffMember> | null>(null);
  readonly loading = signal(false);
  readonly error = signal<string | null>(null);
  readonly words = words;
  readonly letters = initials;

  constructor() {
    this.load(0);
  }

  load(page: number): void {
    this.request?.unsubscribe();
    this.loading.set(true);
    this.error.set(null);
    let params = new HttpParams().set('page', page).set('size', 20);
    if (this.term.trim()) params = params.set('term', this.term.trim());
    this.request = this.http.get<ApiResponse<PageResponse<StaffMember>>>(`${environment.apiBase}/users`,
      { params, context: new HttpContext().set(SHOWS_OWN_ERRORS, true) }).pipe(map((r) => r.data)).subscribe({
      next: (p) => {
        this.page.set(p);
        this.loading.set(false);
      },
      error: (e) => {
        this.page.set(null);
        this.loading.set(false);
        this.error.set(refusal(e));
      }
    });
  }

  roles(u: StaffMember): string {
    return u.roles.map(roleName).join(', ');
  }

  branches(u: StaffMember): string {
    return u.facilityIds.map((id) => this.directory.nameOf(id) ?? id.slice(0, 8)).join(', ') || 'None';
  }
}
