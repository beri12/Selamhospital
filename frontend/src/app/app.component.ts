import { CommonModule } from '@angular/common';
import { ChangeDetectionStrategy, Component, computed, effect, inject, signal } from '@angular/core';
import { NavigationEnd, Router, RouterLink, RouterOutlet } from '@angular/router';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { filter } from 'rxjs';
import { AuthService } from './core/auth/auth.service';
import { IdleLockService } from './core/idle-lock.service';
import { FacilityDirectory } from './core/organization/facility-directory.service';
import { NotificationService } from './shared/components/notification.service';
import { WorkService } from './core/work/work.service';
import { SidebarComponent } from './shell/sidebar.component';
import { TopBarComponent } from './shell/top-bar.component';

const NARROW = 'selam.sidebar.narrow';

/**
 * The workstation shell: sidebar, top bar, work area. The sidebar and the top
 * bar never scroll away, and the facility switch is always in reach, because
 * staff cover more than one branch.
 */
@Component({
    changeDetection: ChangeDetectionStrategy.Eager,
    selector: 'selam-root',
    imports: [CommonModule, RouterOutlet, RouterLink, SidebarComponent, TopBarComponent],
    template: `
    @if (auth.currentUser(); as user) {
      <div class="flex min-h-screen">
        <a href="#work" (click)="$event.preventDefault(); work.focus()"
           class="sr-only focus:not-sr-only focus:fixed focus:top-2 focus:left-2 focus:z-50 focus:bg-white focus:px-4 focus:py-2 focus:rounded-control focus:font-semibold">Skip to the work area</a>
        @if (drawer()) {
          @if (drawerOpen()) {
            <div class="no-print fixed inset-0 z-40 bg-navy/40" (click)="drawerOpen.set(false)" aria-hidden="true"></div>
            <div class="no-print fixed inset-y-0 left-0 z-50 w-[260px] bg-white shadow-pop overflow-y-auto" (keydown.escape)="drawerOpen.set(false)">
              <selam-sidebar (chosen)="drawerOpen.set(false)" />
            </div>
          }
        } @else {
          <div class="no-print sticky top-0 h-screen shrink-0 bg-white border-r border-line overflow-y-auto overflow-x-hidden transition-[width] duration-200"
               [class]="narrow() ? 'w-[72px]' : 'w-[220px]'">
            <selam-sidebar [narrow]="narrow()" />
          </div>
        }

        <div class="flex-1 min-w-0 flex flex-col">
          <selam-top-bar class="no-print sticky top-0 z-30 block" [switching]="switching()" [drawer]="drawer()"
                         [menuOpen]="drawer() ? drawerOpen() : !narrow()" (menu)="toggleMenu()"
                         (facility)="switchFacility($event)" (signOut)="signOut()" />

          @if (user.mfaEnrolBy && !user.mfaEnrolmentOnly) {
            <div role="status" class="bg-warning-soft border-b border-warning/40 px-7 py-3 text-sm text-caution">
              Your role needs an authenticator app. Set one up by {{ user.mfaEnrolBy | date: 'd MMM y' }};
              after that, a password alone will not open your work.
              <a routerLink="/account/authenticator" class="font-bold underline">Set it up now</a>
            </div>
          }

          @if (idle.warning()) {
            <div role="alert" class="bg-warning-soft border-b border-warning/40 px-7 py-3 text-sm text-caution">
              This workstation locks in {{ idle.secondsRemaining() }} seconds.
            </div>
          }

          <main #work id="work" tabindex="-1" class="flex-1 min-w-0 px-4 sm:px-6 py-6 outline-none">
            <router-outlet />
          </main>

          <!-- Messages from the server and the offline queue. Clinical alerts stay until acknowledged. -->
          <div aria-live="polite" class="fixed bottom-5 right-5 flex flex-col gap-2 max-w-sm z-[60]">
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

  private readonly waitingWork = inject(WorkService);
  readonly directory = inject(FacilityDirectory);
  readonly notifications = inject(NotificationService);
  readonly switching = signal(false);

  /** Below this width the sidebar is a drawer; above it the person may fold it to icons. */
  private readonly wide = window.matchMedia?.('(min-width: 1024px)');
  readonly drawer = signal(this.wide ? !this.wide.matches : false);
  readonly drawerOpen = signal(false);
  readonly narrow = signal(localStorage.getItem(NARROW) === 'yes');

  constructor() {
    this.idle.start();
    this.wide?.addEventListener('change', (e) => {
      this.drawer.set(!e.matches);
      this.drawerOpen.set(false);
    });
    // The bell and the counters stay recent while people move about, without polling behind their work.
    this.router.events.pipe(filter((e) => e instanceof NavigationEnd), takeUntilDestroyed())
      .subscribe(() => this.waitingWork.refreshIfOlderThan(60));
    // Facility names are loaded once per signed-in session.
    const signedInAs = computed(() => this.auth.currentUser()?.userId ?? null);
    effect(
      () => {
        if (signedInAs()) {
          this.directory.refresh();
        } else {
          this.directory.clear();
        }
      }
    );
  }

  toggleMenu(): void {
    if (this.drawer()) {
      this.drawerOpen.set(!this.drawerOpen());
      return;
    }
    this.narrow.set(!this.narrow());
    localStorage.setItem(NARROW, this.narrow() ? 'yes' : 'no');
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
    this.drawerOpen.set(false);
    this.auth.logout().subscribe(() => this.router.navigate(['/sign-in']));
  }
}
