import { CommonModule } from '@angular/common';
import { Component, computed, inject } from '@angular/core';
import { Router, RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { AuthService } from './core/auth/auth.service';
import { IdleLockService } from './core/idle-lock.service';
import { SyncChipComponent } from './shared/components/sync-chip.component';

const NAV = [
  { path: '/reception', label: 'Patients', roles: ['RECEPTIONIST', 'HOSPITAL_ADMIN', 'BRANCH_ADMIN', 'ORG_ADMIN', 'SUPER_ADMIN'] },
  { path: '/queue', label: 'Queue', roles: ['RECEPTIONIST', 'NURSE', 'DOCTOR'] },
  { path: '/laboratory', label: 'Laboratory', roles: ['LAB_TECHNICIAN', 'PATHOLOGIST'] }
];

/**
 * The workstation shell: rail, top bar, work area. It matches the layout frame
 * on the design canvas, including the rule that the rail never scrolls away and
 * the facility switch is always in reach, because staff cover more than one
 * branch.
 */
@Component({
  selector: 'selam-root',
  standalone: true,
  imports: [CommonModule, RouterOutlet, RouterLink, RouterLinkActive, SyncChipComponent],
  template: `
    @if (auth.currentUser(); as user) {
      <div class="flex flex-wrap items-stretch min-h-screen">
        <nav aria-label="Modules"
             class="flex-[1_1_232px] max-w-[232px] min-w-[200px] bg-ink p-3 flex flex-col gap-1">
          <div class="flex items-center gap-3 px-2.5 pt-2 pb-4">
            <span class="w-[34px] h-[34px] rounded-[10px] bg-teal flex items-center justify-center">
              <svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="#fff" stroke-width="2.2"
                   stroke-linecap="round" aria-hidden="true">
                <path d="M2 12h3.5l2-5 3 10 2.5-7 1.8 4H22"></path>
              </svg>
            </span>
            <span class="font-display text-base font-bold text-white">Selam HMS</span>
          </div>

          @for (item of nav(); track item.path) {
            <a [routerLink]="item.path" routerLinkActive="bg-teal text-white font-bold"
               class="flex items-center gap-3 min-h-[42px] px-3 rounded-field text-[13.5px] text-[#9FB6BF] no-underline">
              {{ item.label }}
            </a>
          }
        </nav>

        <div class="flex-[999_1_760px] min-w-0 flex flex-col">
          <header class="bg-white border-b border-line px-7 py-3 flex flex-wrap items-center gap-3.5">
            <!-- Facility names come from the organisation service, which is not built yet. -->
            <span class="text-[13px] text-slate">
              Facility
              <span class="font-semibold tabular-nums" [title]="user.facilityId ?? ''">
                {{ user.facilityId ? user.facilityId.slice(0, 8) : 'none assigned' }}
              </span>
            </span>
            <div class="flex-1"></div>
            <selam-sync-chip />
            @if (auth.isBreakGlass) {
              <span role="alert" class="px-3 py-1.5 rounded-full text-xs font-bold text-[#8A4A12] bg-[#FBEEE1] border border-[#EBD3B8]">
                Break glass access, expires in 60 minutes
              </span>
            }
            <span class="text-[13px] font-semibold">{{ user.fullName }}</span>
            <button type="button" (click)="signOut()"
                    class="min-h-[40px] px-3.5 rounded-field border border-line text-[13px] font-semibold text-slate">
              Sign out
            </button>
          </header>

          @if (idle.warning()) {
            <div role="alert" class="bg-[#FBEEE1] border-b border-[#EBD3B8] px-7 py-3 text-sm text-[#8A4A12]">
              This workstation locks in {{ idle.secondsRemaining() }} seconds.
            </div>
          }

          <main class="flex-1 min-w-0 px-7 py-6">
            <router-outlet />
          </main>
        </div>
      </div>
    } @else {
      <main class="min-h-screen px-6 py-10">
        <router-outlet />
      </main>
    }
  `
})
export class AppComponent {
  readonly auth = inject(AuthService);
  readonly idle = inject(IdleLockService);

  private readonly router = inject(Router);

  /** Only the modules this user's roles open. The server enforces the same rule. */
  readonly nav = computed(() =>
    NAV.filter((item) => this.auth.hasRole(...item.roles)).map(({ path, label }) => ({ path, label }))
  );

  signOut(): void {
    this.auth.logout().subscribe(() => this.router.navigate(['/sign-in']));
  }

  constructor() {
    this.idle.start();
  }
}
