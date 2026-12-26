import { CommonModule } from '@angular/common';
import { ChangeDetectionStrategy, Component, computed, effect, inject, signal } from '@angular/core';
import { Router, RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { AuthService } from './core/auth/auth.service';
import { IdleLockService } from './core/idle-lock.service';
import { FacilityDirectory } from './core/organization/facility-directory.service';
import { NotificationService } from './shared/components/notification.service';
import { CardScanComponent } from './features/patients/card-scan.component';
import { SyncChipComponent } from './shared/components/sync-chip.component';

interface NavItem {
  path: string;
  label: string;
  roles?: string[];
  permissions?: string[];
}

/** A module appears when the user holds one of its roles or one of its permissions. */
const NAV: NavItem[] = [
  { path: '/reception', label: 'Patients', roles: ['RECEPTIONIST', 'HOSPITAL_ADMIN', 'BRANCH_ADMIN', 'ORG_ADMIN', 'SUPER_ADMIN'] },
  { path: '/appointments', label: 'Appointments', permissions: ['appointment.manage', 'queue.manage'] },
  { path: '/queue', label: 'Queue', permissions: ['queue.manage', 'queue.call', 'triage.record'] },
  { path: '/laboratory', label: 'Laboratory', permissions: ['lab.collect', 'lab.process', 'lab.verify'] },
  { path: '/radiology', label: 'Radiology', permissions: ['imaging.perform', 'imaging.report'] },
  { path: '/radiology/procedures', label: 'Imaging examinations', permissions: ['imaging.catalogue.manage'] },
  { path: '/pharmacy', label: 'Pharmacy', permissions: ['pharmacy.dispense'] },
  { path: '/pharmacy/stock', label: 'Pharmacy stock', permissions: ['stock.manage'] },
  { path: '/wards', label: 'Wards and beds', permissions: ['admission.manage', 'admission.request', 'ward.manage'] },
  { path: '/nursing', label: 'Nursing station', permissions: ['medication.administer'] },
  { path: '/billing', label: 'Cashier', permissions: ['billing.collect', 'billing.invoice'] },
  { path: '/organisation', label: 'Organisation', permissions: ['facility.manage'] },
  { path: '/clinic-sessions', label: 'Clinic sessions', permissions: ['schedule.manage'] },
  { path: '/catalogue', label: 'Services and prices', permissions: ['tariff.manage', 'billing.approve'] },
  { path: '/access-reviews', label: 'Emergency access reviews', permissions: ['access.review'] }
];

/**
 * The workstation shell: rail, top bar, work area. It matches the layout frame
 * on the design canvas, including the rule that the rail never scrolls away and
 * the facility switch is always in reach, because staff cover more than one
 * branch.
 */
@Component({
    changeDetection: ChangeDetectionStrategy.Eager,
    selector: 'selam-root',
    imports: [CommonModule, RouterOutlet, RouterLink, RouterLinkActive, SyncChipComponent, CardScanComponent],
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
            <a [routerLink]="item.path" routerLinkActive="bg-teal text-white font-bold" [routerLinkActiveOptions]="{ exact: item.path === '/pharmacy' }"
               class="flex items-center gap-3 min-h-[42px] px-3 rounded-field text-[13.5px] text-[#9FB6BF] no-underline">
              {{ item.label }}
            </a>
          }
        </nav>

        <div class="flex-[999_1_760px] min-w-0 flex flex-col">
          <header class="bg-white border-b border-line px-7 py-3 flex flex-wrap items-center gap-3.5">
            @if (user.allowedFacilities.length > 1) {
              <label class="sr-only" for="facility">Facility</label>
              <select id="facility" [disabled]="switching()" (change)="switchFacility($any($event.target).value)"
                      class="min-h-[40px] px-2.5 border border-line rounded-field text-[13px] font-semibold">
                @for (id of user.allowedFacilities; track id) {
                  <option [value]="id" [selected]="id === user.facilityId">{{ facilityName(id) }}</option>
                }
              </select>
            } @else {
              <span class="text-[13px] text-slate">
                Facility
                <span class="font-semibold">{{ user.facilityId ? facilityName(user.facilityId) : 'none assigned' }}</span>
              </span>
            }
            @if (canOpenCards()) {
              <selam-card-scan />
            }
            <div class="flex-1"></div>
            <selam-sync-chip />
            <a routerLink="/account/authenticator" class="text-[13px] font-semibold text-ink no-underline"
               title="Account security">{{ user.fullName }}</a>
            <button type="button" (click)="signOut()"
                    class="min-h-[40px] px-3.5 rounded-field border border-line text-[13px] font-semibold text-slate">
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

          <main class="flex-1 min-w-0 px-7 py-6">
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
        (item.roles ?? []).some((r) => this.auth.hasRole(r)) ||
        (item.permissions ?? []).some((p) => this.auth.hasPermission(p))
    ).map(({ path, label }) => ({ path, label }))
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
