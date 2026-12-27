import { ChangeDetectionStrategy, Component, computed, effect, inject, input, output, signal } from '@angular/core';
import { RouterLink, RouterLinkActive } from '@angular/router';
import { AuthService } from '../core/auth/auth.service';
import { EXACT, NAV, NavItem, opens } from '../core/navigation';
import { FacilityDirectory } from '../core/organization/facility-directory.service';
import { OrganizationService } from '../core/organization/organization.service';
import { WorkService } from '../core/work/work.service';
import { IconComponent } from '../shared/components/icon.component';
import { environment } from '../../environments/environment';

interface Section { group: string | null; items: NavItem[]; }

const FOLDED = 'selam.sidebar.folded';

/** The sidebar: the modules this person's roles and permissions open, and nothing else. */
@Component({
  changeDetection: ChangeDetectionStrategy.Eager,
  selector: 'selam-sidebar',
  imports: [RouterLink, RouterLinkActive, IconComponent],
  host: { class: 'flex flex-col min-h-full' },
  template: `
    <div class="flex items-center gap-3 px-5 pt-5 pb-5" [class.!px-0]="narrow()" [class.justify-center]="narrow()">
      <svg width="38" height="38" viewBox="0 0 40 40" aria-hidden="true" class="shrink-0">
        <path d="M20 36C9 28.5 4 22.2 4 14.8 4 9.4 8.1 5.5 13 5.5c2.9 0 5.4 1.4 7 3.7 1.6-2.3 4.1-3.7 7-3.7 4.9 0 9 3.9 9 9.3C36 22.2 31 28.5 20 36z" fill="#1677E8"/>
        <path d="M20 36c-4.600-3.100-8.100-6-10.700-8.800C15 27 26 24 35.300 11c.500 1.200.700 2.500.700 3.800C36 22.200 31 28.500 20 36z" fill="#16A6A0"/>
        <path d="M17.600 13h4.800v4.600H27v4.800h-4.600V27h-4.800v-4.600H13v-4.800h4.600z" fill="#fff"/>
      </svg>
      @if (!narrow()) {
        <span class="flex flex-col leading-tight min-w-0">
          <span class="text-[18px] font-extrabold tracking-tight text-navy">Selam HMS</span>
          <span class="text-[11.5px] font-medium text-brand-deep truncate" [title]="hospital()">{{ hospital() }}</span>
        </span>
      }
    </div>

    <nav aria-label="Modules" class="flex flex-col gap-0.5 px-3">
      @for (s of sections(); track s.group ?? s.items[0].path) {
        @if (s.group && !narrow()) {
          <button type="button" (click)="toggle(s.group)" [attr.aria-expanded]="!folded().has(s.group)"
                  class="mt-2 min-h-[30px] px-3 flex items-center rounded-control text-[11px] font-semibold uppercase tracking-wide text-mute hover:text-ink">
            <span class="mr-auto">{{ s.group }}</span>
            <selam-icon name="chevron-down" [size]="14" class="transition-transform duration-200" [class.-rotate-90]="folded().has(s.group)" />
          </button>
        }
        <div class="grid transition-[grid-template-rows] duration-200"
             [class]="s.group && folded().has(s.group) && !narrow() ? 'grid-rows-[0fr]' : 'grid-rows-[1fr]'">
          <div class="overflow-hidden flex flex-col gap-0.5"
               [style.visibility]="s.group && folded().has(s.group) && !narrow() ? 'hidden' : 'visible'">
            @for (item of s.items; track item.path) {
              <a [routerLink]="item.path" routerLinkActive="active !bg-brand !text-white font-semibold" (click)="chosen.emit()"
                 [routerLinkActiveOptions]="{ exact: exact.includes(item.path) }" ariaCurrentWhenActive="page"
                 [attr.title]="narrow() ? item.label : null"
                 class="group relative flex items-center gap-2.5 min-h-[40px] px-3 rounded-control text-[13px] text-slate no-underline transition-colors hover:bg-brand-soft hover:text-brand-deep"
                 [class.justify-center]="narrow()">
                <selam-icon [name]="item.icon" [size]="18" />
                <span [class]="narrow() ? 'sr-only' : 'mr-auto truncate'">{{ item.label }}</span>
                @if (work.counter(item.path); as n) {
                  <span class="min-w-[20px] h-5 px-1.5 rounded-full text-[11px] font-bold tabular-nums inline-flex items-center justify-center bg-brand-soft text-brand-deep group-[.active]:bg-white"
                        [class]="narrow() ? 'absolute -top-1 -right-1.5 scale-[.85] !bg-brand !text-white ring-2 ring-white' : ''">
                    {{ n > 99 ? '99+' : n }}<span class="sr-only"> waiting</span>
                  </span>
                }
              </a>
            }
          </div>
        </div>
      }
    </nav>

    <div class="flex-1 min-h-6"></div>

    @if (!narrow()) {
      <section aria-label="Selam Staff app" class="mx-3 rounded-card border border-line bg-gradient-to-br from-brand-soft to-teal-soft p-4 flex gap-2 overflow-hidden">
        <div class="flex flex-col gap-1.5 min-w-0">
          <span class="text-[13px] font-bold text-navy">Selam Staff app</span>
          <span class="text-[11.5px] leading-snug text-slate">Your patients, queue and results on your phone. Ask your administrator to install it.</span>
        </div>
        <svg width="54" height="92" viewBox="0 0 54 92" aria-hidden="true" class="shrink-0 -mb-6 rotate-6">
          <rect x="1" y="1" width="52" height="90" rx="9" fill="#17324F"/><rect x="4" y="4" width="46" height="84" rx="6.500" fill="#fff"/>
          <rect x="4" y="4" width="46" height="24" rx="6.500" fill="#1677E8"/><rect x="9" y="11" width="22" height="3" rx="1.500" fill="#fff"/>
          <rect x="9" y="17" width="14" height="2.500" rx="1.200" fill="#fff" opacity=".7"/>
          <rect x="8" y="33" width="38" height="13" rx="3" fill="#EDF6FF"/><rect x="8" y="50" width="38" height="13" rx="3" fill="#EAF9F7"/>
          <circle cx="14.500" cy="39.500" r="3" fill="#1677E8"/><circle cx="14.500" cy="56.500" r="3" fill="#16A6A0"/>
          <rect x="21" y="38" width="19" height="3" rx="1.500" fill="#B9CBE0"/><rect x="21" y="55" width="15" height="3" rx="1.500" fill="#B5DBD8"/>
          <rect x="8" y="67" width="38" height="13" rx="3" fill="#F7F9FC"/>
        </svg>
      </section>
      <div class="px-5 py-4 flex flex-col gap-1 text-[11.5px] text-mute">
        @if (support(); as s) {
          <a [href]="s.href" class="inline-flex items-center gap-1.5 font-semibold text-brand-deep no-underline hover:underline">
            <selam-icon name="phone" [size]="13" /> Hospital support
          </a>
          <span class="truncate" [title]="s.text">{{ s.text }}</span>
        }
        <span>Selam HMS {{ version }}</span>
      </div>
    }
  `
})
export class SidebarComponent {
  private readonly auth = inject(AuthService);
  private readonly directory = inject(FacilityDirectory);
  private readonly organization = inject(OrganizationService);
  readonly work = inject(WorkService);

  /** Icons only. */
  readonly narrow = input(false);
  /** A module was chosen, so a drawer may close. */
  readonly chosen = output<void>();

  readonly exact = EXACT;
  readonly version = environment.version;
  readonly folded = signal<Set<string>>(new Set(read(FOLDED)));
  private readonly profile = signal<{ name: string; phone: string | null; email: string | null } | null>(null);

  readonly sections = computed<Section[]>(() => {
    const sections: Section[] = [];
    for (const item of NAV.filter((i) => opens(i, this.auth))) {
      const last = sections[sections.length - 1];
      if (last && last.group === (item.group ?? null)) last.items.push(item);
      else sections.push({ group: item.group ?? null, items: [item] });
    }
    // A heading over a single module says nothing the module's own name does not.
    return sections.map((s) => (s.items.length === 1 ? { ...s, group: null } : s));
  });

  readonly hospital = computed(() => this.profile()?.name ?? this.directory.nameOf(this.auth.facilityId()) ?? 'Hospital platform');

  /** The branch's own number or address; the hospital's when the branch has none. */
  readonly support = computed(() => {
    const id = this.auth.facilityId();
    const details = id ? this.directory.byId().get(id)?.details : null;
    const phone = details?.phone || this.profile()?.phone;
    const email = details?.email || this.profile()?.email;
    return phone ? { href: `tel:${phone.replace(/\s/g, '')}`, text: phone } : email ? { href: `mailto:${email}`, text: email } : null;
  });

  constructor() {
    const user = computed(() => {
      const u = this.auth.currentUser();
      return u && !u.mfaEnrolmentOnly ? u.userId : null;
    });
    effect(() => {
      this.profile.set(null);
      if (!user()) return;
      this.work.quietly(this.organization.profile()).subscribe({
        next: (p) => this.profile.set({ name: p.displayName, phone: p.phone ?? null, email: p.email ?? null }),
        error: () => this.profile.set(null)
      });
    });
  }

  toggle(group: string): void {
    const next = new Set(this.folded());
    if (!next.delete(group)) next.add(group);
    this.folded.set(next);
    localStorage.setItem(FOLDED, JSON.stringify([...next]));
  }
}

function read(key: string): string[] {
  try {
    const value = JSON.parse(localStorage.getItem(key) ?? '[]');
    return Array.isArray(value) ? value : [];
  } catch {
    return [];
  }
}
