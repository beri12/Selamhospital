import { inject } from '@angular/core';
import { CanActivateFn, Router } from '@angular/router';
import { AuthService } from './auth.service';

/**
 * Route guard. It keeps a user out of a screen their role has no business in,
 * which matters most on a shared workstation where the previous person may
 * still have a tab open. It is a convenience: every service checks again.
 */
export const roleGuard = (...roles: string[]): CanActivateFn => {
  return (_route, state) => {
    const auth = inject(AuthService);
    const router = inject(Router);

    if (!auth.isAuthenticated()) {
      return router.createUrlTree(['/sign-in'], { queryParams: { returnUrl: state.url } });
    }
    if (roles.length > 0 && !auth.hasRole(...roles)) {
      return router.createUrlTree(['/not-permitted']);
    }
    return true;
  };
};

/** Sends a signed in user away from the sign in screen. */
export const anonymousOnly: CanActivateFn = () => {
  const auth = inject(AuthService);
  return auth.isAuthenticated() ? inject(Router).createUrlTree(['/']) : true;
};
