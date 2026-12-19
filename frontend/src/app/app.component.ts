import { CommonModule } from '@angular/common';
import { Component, inject } from '@angular/core';
import { RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { AuthService } from './core/auth/auth.service';
import { IdleLockService } from './core/idle-lock.service';
import { SyncChipComponent } from './shared/components/sync-chip.component';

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

        @for (item of nav; track item.path) {
          <a [routerLink]="item.path" routerLinkActive="bg-teal text-white font-bold"
             class="flex items-center gap-3 min-h-[42px] px-3 rounded-field text-[13.5px] text-[#9FB6BF] no-underline">
            {{ item.label }}
          </a>
        }
      </nav>

      <div class="flex-[999_1_760px] min-w-0 flex flex-col">
        <header class="bg-white border-b border-line px-7 py-3 flex flex-wrap items-center gap-3.5">
          <label class="sr-only" for="facility">Facility</label>
          <select id="facility" class="min-h-[40px] px-2.5 border border-line rounded-field text-[13px] font-semibold">
            <option>Bole branch</option>
            <option>Kality branch</option>
            <option>Adama specialty centre</option>
          </select>
          <div class="flex-1"></div>
          <selam-sync-chip />
          @if (auth.isBreakGlass) {
            <span role="alert" class="px-3 py-1.5 rounded-full text-xs font-bold text-[#8A4A12] bg-[#FBEEE1] border border-[#EBD3B8]">
              Break glass access, expires in 60 minutes
            </span>
          }
        </header>

        @if (idle.warning()) {
          <div role="alert" class="bg-[#FBEEE1] border-b border-[#EBD3B8] px-7 py-3 text-sm text-[#8A4A12]">
            This workstation locks in {{ idle.secondsRemaining() }} seconds. Your draft is saved.
          </div>
        }

        <main class="flex-1 min-w-0 px-7 py-6">
          <router-outlet />
        </main>
      </div>
    </div>
  `
})
export class AppComponent {
  readonly auth = inject(AuthService);
  readonly idle = inject(IdleLockService);

  readonly nav = [
    { path: '/reception', label: 'Patients' },
    { path: '/queue', label: 'Appointments' },
    { path: '/laboratory', label: 'Laboratory' }
  ];

  constructor() {
    this.idle.start();
  }
}
