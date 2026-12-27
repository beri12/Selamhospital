import { inject } from '@angular/core';
import { CanActivateFn, Router } from '@angular/router';
import { AuthService } from './auth.service';
import { DASHBOARD } from './landing';

/** The root path opens the dashboard. */
export const landingRedirect: CanActivateFn = () => {
  const auth = inject(AuthService);
  const router = inject(Router);
  const user = auth.currentUser();
  if (!user) return router.parseUrl('/sign-in');
  return router.parseUrl(user.mfaEnrolmentOnly ? '/account/authenticator' : DASHBOARD);
};
