import { DestroyRef, Injectable, inject, signal } from '@angular/core';
import { Router } from '@angular/router';
import { AuthService } from './auth/auth.service';
import { environment } from '../../environments/environment';

/**
 * Shared workstations lock after ten idle minutes. A warning appears first,
 * because a nurse holding a syringe should not lose a half written note.
 * Drafts are kept locally and restored after the next sign in.
 */
@Injectable({ providedIn: 'root' })
export class IdleLockService {
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly destroyRef = inject(DestroyRef);

  readonly secondsRemaining = signal(environment.idleLockSeconds);
  readonly warning = signal(false);

  private timer?: number;

  start(): void {
    ['mousemove', 'keydown', 'click', 'touchstart'].forEach((event) =>
      window.addEventListener(event, this.reset, { passive: true })
    );
    this.tick();
    this.destroyRef.onDestroy(() => this.stop());
  }

  stop(): void {
    if (this.timer) window.clearInterval(this.timer);
    ['mousemove', 'keydown', 'click', 'touchstart'].forEach((event) =>
      window.removeEventListener(event, this.reset)
    );
  }

  private readonly reset = (): void => {
    this.secondsRemaining.set(environment.idleLockSeconds);
    this.warning.set(false);
  };

  private tick(): void {
    this.timer = window.setInterval(() => {
      if (!this.auth.isAuthenticated()) {
        this.reset();
        return;
      }
      const left = this.secondsRemaining() - 1;
      this.secondsRemaining.set(left);
      this.warning.set(left <= 45 && left > 0);
      if (left <= 0) {
        // Ends the session on the server too, so the refresh token cannot be reused.
        this.auth.logout().subscribe(() => this.router.navigate(['/sign-in']));
        this.reset();
      }
    }, 1000);
  }
}
