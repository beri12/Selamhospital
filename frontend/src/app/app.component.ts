import { CommonModule } from '@angular/common';
import { ChangeDetectionStrategy, Component, computed, effect, inject, signal } from '@angular/core';
import { Router, RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { AuthService } from './core/auth/auth.service';
import { IdleLockService } from './core/idle-lock.service';
import { FacilityDirectory } from './core/organization/facility-directory.service';
import { NotificationService } from './shared/components/notification.service';
import { CardScanComponent } from './features/patients/card-scan.component';
import { SyncChipComponent } from './shared/components/sync-chip.component';
import { IconComponent } from './shared/components/icon.component';
import { NAV, initials, roleName } from './core/navigation';

/**
 * The workstation shell: rail, top bar, work area. It matches the layout frame
 * on the design canvas, including the rule that the rail never scrolls away and
 * the facility switch is always in reach, because staff cover more than one
 * branch.
 */
@Component({
    changeDetection: ChangeDetectionStrategy.Eager,
    selector: 'selam-root',
    imports: [CommonModule, RouterOutlet, RouterLink, RouterLinkActive, SyncChipComponent, CardScanComponent, IconComponent],
    template: `
    @if (auth.currentUser(); as user) {
      <div class="flex flex-wrap items-stretch min-h-screen">
        <nav aria-label="Modules"
             class="flex-[1_1_248px] max-w-[248px] min-w-[208px] bg-white border-r border-line px-4 py-5 flex flex-col gap-1">
          <div class="flex items-center gap-3 px-2 pb-6">
            <span class="w-10 h-10 rounded-xl bg-brand flex items-center justify-center shadow-card">
              <svg width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="#fff" stroke-width="2.2"
                   stroke-linecap="round" aria-hidden="true">
                <path d="M2 12h3.5l2-5 3 10 2.5-7 1.8 4H22"></path>
              </svg>
            </span>
            <span class="flex flex-col leading-tight">
              <span class="font-display text-[17px] font-extrabold text-ink">Selam HMS</span>
              <span class="text-[11.5px] font-semibold text-brand">Hospital platform</span>
            </span>
          </div>

          @for (item of nav(); track item.path) {
            <a [routerLink]="item.path" routerLinkActive="!bg-brand !text-white font-semibold shadow-card"
               [routerLinkActiveOptions]="{ exact: item.path === '/pharmacy' || item.path === '/radiology' }"
               class="flex items-center gap-3 min-h-[44px] px-3 rounded-control text-[14px] text-slate no-underline hover:bg-canvas hover:text-ink">
              <selam-icon [name]="item.icon" [size]="19" />
              {{ item.label }}
            </a>
          }
        </nav>

        <div class="flex-[999_1_760px] min-w-0 flex flex-col">
          <header class="bg-white border-b border-line px-7 py-3.5 flex flex-wrap items-center gap-3.5">
            @if (canOpenCards()) {
              <selam-card-scan />
            }
            @if (user.allowedFacilities.length > 1) {
              <label class="sr-only" for="facility">Facility</label>
              <select id="facility" [disabled]="switching()" (change)="switchFacility($any($event.target).value)"
                      class="min-h-[42px] px-3 border border-line rounded-control bg-canvas text-[13px] font-semibold">
                @for (id of user.allowedFacilities; track id) {
                  <option [value]="id" [selected]="id === user.facilityId">{{ facilityName(id) }}</option>
                }
              </select>
            } @else {
              <span class="text-[13px] text-slate">
                Facility
                <span class="font-semibold text-ink">{{ user.facilityId ? facilityName(user.facilityId) : 'none assigned' }}</span>
              </span>
            }
            <div class="flex-1"></div>
            <selam-sync-chip />
            <a routerLink="/account/authenticator" class="flex items-center gap-3 no-underline" title="Account security">
              <span class="w-10 h-10 rounded-full bg-brand-soft text-brand-deep font-bold text-sm flex items-center justify-center"
                    aria-hidden="true">{{ initialsOf(user.fullName) }}</span>
              <span class="flex flex-col leading-tight">
                <span class="text-[13.5px] font-semibold text-ink">{{ user.fullName }}</span>
                <span class="text-xs text-mute">{{ roleOf(user.roles) }}</span>
              </span>
            </a>
            <button type="button" (click)="signOut()"
                    class="min-h-[40px] px-3.5 rounded-control border border-line text-[13px] font-semibold text-slate hover:bg-canvas">
              Sign out
            </button>
          </header>

          @if (user.mfaEnrolBy && !user.mfaEnrolmentOnly) {
            <div role="status" class="bg-[#FBEEE1] border-b border-[#EBD3B8] px-7 py-3 text-sm text-[#8A4A12]">
              Your role needs an authenticator app. Set one up by {{ user.mfaEnrolBy | date: 'd MMM y' }};
              after that, a password alone will not open your work.
              <a routerLink="/account/authenticator" class="font-bold underline">Set it up now</a>
            </div>
          }

          @if (idle.warning()) {
            <div role="alert" class="bg-[#FBEEE1] border-b border-[#EBD3B8] px-7 py-3 text-sm text-[#8A4A12]">
              This workstation locks in {{ idle.secondsRemaining() }} seconds.
            </div>
          }

          <main class="flex-1 min-w-0 px-8 py-7">
            <router-outlet />
          </main>

          <!-- Messages from the server and the offline queue. Clinical alerts stay until acknowledged. -->
          <div aria-live="polite" class="fixed bottom-5 right-5 flex flex-col gap-2 max-w-sm z-50">
            @for (n of notifications.current(); track n.id) {
              <div role="status" class="px-4 py-3 rounded-field border text-sm shadow-sm bg-white flex items-start gap-3"
                   [class.border-critical]="n.tone === 'error' || n.tone === 'clinical'"
                   [class.border-caution]="n.tone === 'warn'"
                   [class.border-line]="n.tone === 'info' || n.tone === 'success'">
                <span class="flex-1">{{ n.message }}</span>
                <button type="button" (click)="notifications.acknowledge(n.id)"
                        class="text-xs font-bold text-slate underline">
                  {{ n.requiresAcknowledgement ? 'Acknowledge' : 'Dismiss' }}
                </button>
              </div>
            }
          </div>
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
  readonly directory = inject(FacilityDirectory);
  readonly notifications = inject(NotificationService);
  readonly switching = signal(false);

  /** Anyone who may read patient records can open one from a card. */
  readonly canOpenCards = computed(() => !!this.auth.currentUser() && this.auth.hasPermission('patient.read'));

  /** Only the modules this user's roles or permissions open. The server enforces the same rule. */
  readonly nav = computed(() =>
    NAV.filter(
      (item) =>
        item.everyone ||
        (item.roles ?? []).some((r) => this.auth.hasRole(r)) ||
        (item.permissions ?? []).some((p) => this.auth.hasPermission(p))
    )
  );

  constructor() {
    this.idle.start();
    // Facility names are loaded once per signed-in session.
    const signedInAs = computed(() => this.auth.currentUser()?.userId ?? null);
    effect(
      () => {
        if (signedInAs()) {
          this.directory.refresh();
        } else {
          this.directory.clear();
        }
      },
      { allowSignalWrites: true }
    );
  }

  initialsOf(fullName: string): string {
    return initials(fullName);
  }

  /** The first role, in words, under the person's name. */
  roleOf(roles: string[]): string {
    return roles.length ? roleName(roles[0]) : '';
  }

  /** The name when known; otherwise the start of the identifier, so two facilities never look alike. */
  facilityName(id: string): string {
    return this.directory.nameOf(id) ?? `Facility ${id.slice(0, 8)}`;
  }

  switchFacility(facilityId: string): void {
    if (facilityId === this.auth.facilityId()) return;
    this.switching.set(true);
    this.auth.switchFacility(facilityId).subscribe({
      next: () => {
        this.switching.set(false);
        // Screens hold data for the facility they loaded at, so they are opened afresh.
        const current = this.router.url;
        this.router.navigateByUrl('/home', { skipLocationChange: true })
          .then(() => this.router.navigateByUrl(current));
      },
      error: () => {
        this.switching.set(false);
        this.notifications.error('The facility could not be changed.');
      }
    });
  }

  signOut(): void {
    this.auth.logout().subscribe(() => this.router.navigate(['/sign-in']));
  }
}
