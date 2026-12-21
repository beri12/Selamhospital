import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { AuthService } from '../../core/auth/auth.service';

/**
 * Starting screen for roles whose workstation module is not built yet. It says
 * so plainly instead of showing an empty dashboard.
 */
@Component({
  changeDetection: ChangeDetectionStrategy.Eager,
  selector: 'selam-home',
  standalone: true,
  template: `
    @if (auth.currentUser(); as user) {
      <div class="max-w-xl bg-white border border-line rounded-card p-7 flex flex-col gap-3">
        <h1 class="font-display text-2xl font-bold">Signed in as {{ user.fullName }}</h1>
        <p class="text-sm text-slate">Roles: {{ user.roles.join(', ') }}</p>
        <p class="text-sm text-slate leading-relaxed">
          The workstation screens for your role are not available yet. Patient registration, appointments,
          the queue and the laboratory worklist are the screens in this release.
        </p>
      </div>
    }
  `
})
export class HomeComponent {
  readonly auth = inject(AuthService);
}
