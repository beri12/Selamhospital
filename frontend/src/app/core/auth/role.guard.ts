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
    if (auth.currentUser()?.mfaEnrolmentOnly) {
      return router.createUrlTree(['/account/authenticator']);
    }
    if (roles.length > 0 && !auth.hasRole(...roles)) {
      return router.createUrlTree(['/not-permitted']);
    }
    return true;
  };
};

/** Any signed-in user, including one who may only set up an authenticator. */
export const signedIn: CanActivateFn = (_route, state) => {
  const auth = inject(AuthService);
  return auth.isAuthenticated()
    ? true
    : inject(Router).createUrlTree(['/sign-in'], { queryParams: { returnUrl: state.url } });
};

/** Sends a signed in user away from the sign in screen. */
export const anonymousOnly: CanActivateFn = () => {
  const auth = inject(AuthService);
  return auth.isAuthenticated() ? inject(Router).createUrlTree(['/']) : true;
};

/** Lets in a user holding any of the permissions. The server checks the permission again on every call. */
export const permissionGuard = (...permissions: string[]): CanActivateFn => {
  return (_route, state) => {
    const auth = inject(AuthService);
    const router = inject(Router);
    if (!auth.isAuthenticated()) {
      return router.createUrlTree(['/sign-in'], { queryParams: { returnUrl: state.url } });
    }
    if (auth.currentUser()?.mfaEnrolmentOnly) {
      return router.createUrlTree(['/account/authenticator']);
    }
    return permissions.some((p) => auth.hasPermission(p)) ? true : router.createUrlTree(['/not-permitted']);
  };
};
