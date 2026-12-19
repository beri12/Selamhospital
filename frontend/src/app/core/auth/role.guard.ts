import { inject } from '@angular/core';
import { CanActivateFn, Router } from '@angular/router';
import { AuthService } from './auth.service';

/**
 * Route guard. It keeps a user out of a screen their role has no business in,
 * which matters most on a shared workstation where the previous person may
 * still have a tab open.
 */
export const roleGuard = (...roles: string[]): CanActivateFn => {
  return () => {
    const auth = inject(AuthService);
    const router = inject(Router);

    if (!auth.isAuthenticated()) {
      return router.createUrlTree(['/sign-in']);
    }
    if (roles.length > 0 && !auth.hasRole(...roles)) {
      return router.createUrlTree(['/not-permitted']);
    }
    return true;
  };
};
