import { ChangeDetectionStrategy, Component, computed, inject, OnDestroy, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { AuthService } from '../../core/auth/auth.service';
import { NAV, roleName } from '../../core/navigation';
import { FacilityDirectory } from '../../core/organization/facility-directory.service';
import { IconComponent } from '../../shared/components/icon.component';

/**
 * Home: who is signed in, where, and the modules they can open. It shows no
 * figures of its own; every count lives on the module that owns it, from its
 * service, so nothing here can be out of date or made up.
 */
@Component({
  changeDetection: ChangeDetectionStrategy.Eager,
  selector: 'selam-home',
  standalone: true,
  imports: [RouterLink, IconComponent],
  template: `
    @if (auth.currentUser(); as user) {
      <div class="flex flex-col gap-6 max-w-6xl">
        <section class="relative overflow-hidden rounded-card bg-gradient-to-br from-brand-soft via-white to-white border border-line shadow-card px-8 py-8">
          <div class="absolute -right-16 -top-20 w-72 h-72 rounded-full bg-brand/10" aria-hidden="true"></div>
          <div class="absolute right-24 -bottom-24 w-56 h-56 rounded-full bg-brand/5" aria-hidden="true"></div>
          <p class="relative text-lg text-ink">{{ greeting() }},</p>
          <h1 class="relative font-display text-4xl font-extrabold tracking-tight text-brand mb-2">{{ user.fullName }}</h1>
          <p class="relative text-sm text-slate mb-6">{{ roles(user.roles) }}</p>
          <div class="relative flex flex-wrap gap-x-8 gap-y-3 text-sm">
            <span class="flex items-center gap-2 text-ink">
              <selam-icon name="clock" [size]="18" class="text-brand" />
              <span><span class="font-semibold">{{ time() }}</span><span class="text-slate ml-1.5">· {{ date() }}</span></span>
            </span>
            <span class="flex items-center gap-2 text-ink">
              <selam-icon name="building" [size]="18" class="text-brand" />
              <span class="font-semibold">{{ facility() }}</span>
            </span>
          </div>
        </section>

        <section aria-labelledby="modules-heading" class="flex flex-col gap-3">
          <h2 id="modules-heading" class="font-display text-lg font-bold">Your modules</h2>
          @if (modules().length) {
            <div class="grid gap-4 grid-cols-[repeat(auto-fill,minmax(230px,1fr))]">
              @for (m of modules(); track m.path) {
                <a [routerLink]="m.path"
                   class="group bg-white border border-line rounded-card shadow-card p-5 flex flex-col gap-3 no-underline hover:border-brand transition-colors">
                  <span class="w-11 h-11 rounded-xl bg-brand-soft text-brand flex items-center justify-center">
                    <selam-icon [name]="m.icon" [size]="22" />
                  </span>
                  <span class="font-semibold text-ink group-hover:text-brand-deep">{{ m.label }}</span>
                  <span class="text-[13px] text-slate leading-snug">{{ m.description }}</span>
                </a>
              }
            </div>
          } @else {
            <p class="text-sm text-slate bg-white border border-line rounded-card p-5">
              No workstation module is open to your role yet. Ask an administrator if you expected one.
            </p>
          }
        </section>
      </div>
    }
  `
})
export class HomeComponent implements OnDestroy {
  readonly auth = inject(AuthService);
  private readonly directory = inject(FacilityDirectory);

  private readonly now = signal(new Date());
  private readonly timer = setInterval(() => this.now.set(new Date()), 30_000);

  private readonly zone = computed(() => {
    const id = this.auth.facilityId();
    return id ? this.directory.byId().get(id)?.timeZone : undefined;
  });

  readonly modules = computed(() =>
    NAV.filter((m) => !m.everyone && (
      (m.roles ?? []).some((r) => this.auth.hasRole(r)) || (m.permissions ?? []).some((p) => this.auth.hasPermission(p)))));

  /** By the branch's clock, not the screen's. */
  readonly greeting = computed(() => {
    const hour = Number(new Intl.DateTimeFormat('en-GB', { hour: 'numeric', hourCycle: 'h23', timeZone: this.zone() || undefined })
      .format(this.now()));
    return hour < 12 ? 'Good morning' : hour < 17 ? 'Good afternoon' : 'Good evening';
  });

  readonly time = computed(() => new Intl.DateTimeFormat('en-GB',
    { hour: '2-digit', minute: '2-digit', timeZone: this.zone() || undefined }).format(this.now()));

  readonly date = computed(() => new Intl.DateTimeFormat('en-GB',
    { weekday: 'long', day: 'numeric', month: 'long', year: 'numeric', timeZone: this.zone() || undefined }).format(this.now()));

  readonly facility = computed(() => {
    const id = this.auth.facilityId();
    return id ? this.directory.nameOf(id) ?? 'Your facility' : 'No facility assigned';
  });

  roles(roles: string[]): string {
    return roles.map(roleName).join(' · ');
  }

  ngOnDestroy(): void {
    clearInterval(this.timer);
  }
}
