import { ChangeDetectionStrategy, Component, computed, inject, input, output, signal } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import { AuthService } from '../core/auth/auth.service';
import { IconName, initials, roleName } from '../core/navigation';
import { FacilityDirectory } from '../core/organization/facility-directory.service';
import { ago } from '../core/work/dates';
import { Notification, WorkService } from '../core/work/work.service';
import { IconComponent } from '../shared/components/icon.component';
import { SyncChipComponent } from '../shared/components/sync-chip.component';
import { TONES } from '../shared/components/tones';
import { GlobalSearchComponent } from './global-search.component';
import { PopoverDirective } from './popover.directive';

interface Create { label: string; icon: IconName; path: string; permission?: string; roles?: string[]; everyone?: boolean; }

/** What can be started from anywhere, each with the permission its screen asks for. */
const CREATE: Create[] = [
  { label: 'Register a patient', icon: 'user-plus', path: '/reception',
    roles: ['RECEPTIONIST', 'HOSPITAL_ADMIN', 'BRANCH_ADMIN', 'ORG_ADMIN', 'SUPER_ADMIN'] },
  { label: 'Book an appointment', icon: 'calendar', path: '/appointments', permission: 'appointment.manage' },
  { label: 'Add a walk-in', icon: 'queue', path: '/queue', permission: 'queue.manage' },
  { label: 'Open a bill', icon: 'wallet', path: '/billing', permission: 'billing.invoice' },
  { label: 'Receive stock', icon: 'box', path: '/pharmacy/stock', permission: 'stock.manage' },
  { label: 'Write a message', icon: 'message', path: '/messages', everyone: true },
  { label: 'Give a task', icon: 'tasks', path: '/tasks', everyone: true },
  { label: 'Set up a clinic session', icon: 'clock', path: '/clinic-sessions', permission: 'schedule.manage' },
  { label: 'Propose a price', icon: 'tag', path: '/catalogue', permission: 'tariff.manage' }
];

@Component({
  changeDetection: ChangeDetectionStrategy.Eager,
  selector: 'selam-top-bar',
  imports: [RouterLink, IconComponent, SyncChipComponent, GlobalSearchComponent, PopoverDirective],
  template: `
    <header class="bg-white border-b border-line px-4 sm:px-6 py-3 flex flex-wrap items-center gap-x-3 gap-y-2.5">
      <button type="button" (click)="menu.emit()" aria-label="Menu" [attr.aria-expanded]="menuOpen()"
              class="w-10 h-10 rounded-xl border border-line text-slate flex items-center justify-center hover:bg-brand-soft">
        <selam-icon [name]="drawer() ? 'menu' : 'panel'" [size]="18" />
      </button>
      <div class="order-last basis-full md:order-none md:basis-0 md:flex-1 md:max-w-[460px] min-w-0">
        <selam-global-search />
      </div>
      <div class="flex-1 md:flex-none md:ml-auto"></div>

      @if (user().allowedFacilities.length > 1) {
        <label class="sr-only" for="facility">Facility</label>
        <select id="facility" [disabled]="switching()" (change)="facility.emit($any($event.target).value)"
                class="min-h-[40px] max-w-[170px] px-3 border border-line rounded-xl text-[12.5px] font-semibold">
          @for (id of user().allowedFacilities; track id) {
            <option [value]="id" [selected]="id === user().facilityId">{{ facilityName(id) }}</option>
          }
        </select>
      }
      <selam-sync-chip />

      @if (creates().length) {
        <div [(selamPopover)]="creating" #create="popover">
          <button type="button" (click)="create.toggle()" aria-label="Create" [attr.aria-expanded]="creating()"
                  class="w-10 h-10 rounded-full bg-brand text-white flex items-center justify-center shadow-card hover:brightness-95">
            <selam-icon name="plus" [size]="19" />
          </button>
          @if (creating()) {
            <div class="absolute right-0 top-full mt-2 z-40 w-60 bg-white border border-line rounded-card shadow-pop p-1.5 flex flex-col">
              @for (c of creates(); track c.label) {
                <a [routerLink]="c.path" [queryParams]="c.everyone ? { new: 1 } : null" (click)="create.close()"
                   class="min-h-[40px] px-3 rounded-control flex items-center gap-3 text-[13px] font-medium text-ink no-underline hover:bg-brand-soft">
                  <selam-icon [name]="c.icon" [size]="17" class="text-brand" /> {{ c.label }}
                </a>
              }
            </div>
          }
        </div>
      }

      <a routerLink="/messages" [attr.aria-label]="work.unreadMessages() ? 'Messages, ' + work.unreadMessages() + ' unread' : 'Messages'"
         class="relative w-10 h-10 rounded-full text-slate hidden sm:flex items-center justify-center hover:bg-brand-soft">
        <selam-icon name="message" [size]="20" />
        @if (work.unreadMessages(); as n) {
          <span class="absolute top-0 right-0 min-w-[18px] h-[18px] px-1 rounded-full bg-brand text-white text-[10.5px] font-bold tabular-nums flex items-center justify-center ring-2 ring-white">{{ n > 99 ? '99+' : n }}</span>
        }
      </a>

      <div [(selamPopover)]="reading" #bell="popover">
        <button type="button" (click)="toggleBell(bell)" [attr.aria-expanded]="reading()"
                [attr.aria-label]="work.unread() ? 'Notifications, ' + work.unread() + ' unread' : 'Notifications'"
                class="relative w-10 h-10 rounded-full text-slate flex items-center justify-center hover:bg-brand-soft">
          <selam-icon name="bell" [size]="20" />
          @if (work.unread(); as n) {
            <span class="absolute top-0 right-0 min-w-[18px] h-[18px] px-1 rounded-full bg-critical text-white text-[10.5px] font-bold tabular-nums flex items-center justify-center ring-2 ring-white">{{ n > 99 ? '99+' : n }}</span>
          }
        </button>
        @if (reading()) {
          <div class="fixed sm:absolute left-4 right-4 sm:left-auto sm:right-0 sm:top-full mt-2 z-40 sm:w-[360px] bg-white border border-line rounded-card shadow-pop overflow-hidden">
            <h2 class="px-4 pt-3.5 pb-2 text-[14px] font-bold">Notifications</h2>
            <ul class="max-h-[420px] overflow-y-auto pb-2">
              @for (n of work.notifications().slice(0, 30); track n.id) {
                <li>
                  <a [routerLink]="n.path" [queryParams]="n.params" (click)="bell.close()" class="px-4 py-2.5 flex items-start gap-3 no-underline text-ink hover:bg-canvas">
                    <span class="w-8 h-8 rounded-lg flex items-center justify-center shrink-0" [class]="tone(n)"><selam-icon [name]="n.icon" [size]="16" /></span>
                    <span class="flex flex-col gap-0.5 min-w-0">
                      <span class="text-[12.5px] leading-snug">{{ n.text }}</span>
                      <span class="text-[11px] text-mute">{{ when(n.at) }}</span>
                    </span>
                  </a>
                </li>
              } @empty {
                <li class="px-4 pb-3 text-[13px] text-slate">Nothing is waiting for you.</li>
              }
            </ul>
          </div>
        }
      </div>

      <div [(selamPopover)]="profile" #menuBox="popover" class="sm:pl-3 sm:border-l sm:border-line">
        <button type="button" (click)="menuBox.toggle()" [attr.aria-expanded]="profile()" [attr.aria-label]="'Account of ' + user().fullName"
                class="flex items-center gap-2.5 text-left rounded-xl">
          <span class="w-10 h-10 rounded-full bg-brand-soft text-brand-deep font-bold text-[13px] flex items-center justify-center shrink-0" aria-hidden="true">{{ initialsOf() }}</span>
          <span class="hidden lg:flex flex-col leading-tight max-w-[150px]">
            <span class="text-[13px] font-semibold text-ink truncate">{{ user().fullName }}</span>
            <span class="text-[11.5px] text-mute truncate">{{ job() }}</span>
          </span>
          <selam-icon name="chevron-down" [size]="15" class="text-mute hidden sm:inline-flex" />
        </button>
        @if (profile()) {
          <div class="absolute right-0 top-full mt-2 z-40 w-64 bg-white border border-line rounded-card shadow-pop p-1.5 flex flex-col">
            <div class="px-3 py-2.5 mb-1 border-b border-line flex flex-col gap-0.5">
              <span class="text-[13px] font-semibold">{{ user().fullName }}</span>
              <span class="text-[11.5px] text-mute">{{ jobs() }}</span>
              <span class="text-[11.5px] text-mute">{{ user().facilityId ? facilityName(user().facilityId!) : 'No facility assigned' }}</span>
            </div>
            <a routerLink="/account/authenticator" (click)="menuBox.close()"
               class="min-h-[40px] px-3 rounded-control flex items-center gap-3 text-[13px] font-medium text-ink no-underline hover:bg-brand-soft">
              <selam-icon name="shield" [size]="17" class="text-brand" /> Account security
            </a>
            <button type="button" (click)="signOut.emit()"
                    class="min-h-[40px] px-3 rounded-control flex items-center gap-3 text-[13px] font-medium text-critical hover:bg-danger-soft">
              <selam-icon name="logout" [size]="17" /> Sign out
            </button>
          </div>
        }
      </div>
    </header>
  `
})
export class TopBarComponent {
  private readonly auth = inject(AuthService);
  private readonly directory = inject(FacilityDirectory);
  readonly work = inject(WorkService);
  readonly router = inject(Router);

  readonly switching = input(false);
  /** The sidebar is a drawer at this width. */
  readonly drawer = input(false);
  readonly menuOpen = input(true);
  readonly menu = output<void>();
  readonly facility = output<string>();
  readonly signOut = output<void>();

  readonly creating = signal(false);
  readonly reading = signal(false);
  readonly profile = signal(false);

  readonly user = computed(() => this.auth.currentUser()!);
  readonly creates = computed(() => CREATE.filter((c) => c.everyone ||
    (c.permission && this.auth.hasPermission(c.permission)) || (c.roles && this.auth.hasRole(...c.roles))));
  readonly initialsOf = computed(() => initials(this.user().fullName));
  readonly job = computed(() => (this.user().roles.length ? roleName(this.user().roles[0]) : ''));
  readonly jobs = computed(() => this.user().roles.map(roleName).join(' · '));

  toggleBell(bell: PopoverDirective): void {
    bell.toggle();
    if (this.reading()) {
      this.work.refreshIfOlderThan(30);
      this.work.markSeen();
    }
  }

  tone(n: Notification): string {
    return TONES[n.tone];
  }

  when(instant: string): string {
    return ago(instant, new Date());
  }

  /** The name when known; otherwise the start of the identifier, so two facilities never look alike. */
  facilityName(id: string): string {
    return this.directory.nameOf(id) ?? `Facility ${id.slice(0, 8)}`;
  }
}
