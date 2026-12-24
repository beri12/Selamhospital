import { HttpErrorResponse, HttpInterceptorFn, HttpRequest } from '@angular/common/http';
import { inject } from '@angular/core';
import { Router } from '@angular/router';
import { catchError, switchMap, throwError } from 'rxjs';
import { environment } from '../../../environments/environment';
import { AuthService } from './auth.service';

/** Calls that must never carry a bearer token or trigger a refresh. */
const ANONYMOUS = ['/auth/login', '/auth/refresh', '/auth/password/expired'];

export function isAnonymous(req: HttpRequest<unknown>): boolean {
  return ANONYMOUS.some((path) => req.url.endsWith(path));
}

/**
 * Adds the access token to calls to the platform and, when one is refused as
 * expired, refreshes once and retries. A second refusal sends the user to sign in.
 */
export const authInterceptor: HttpInterceptorFn = (req, next) => {
  const auth = inject(AuthService);
  const router = inject(Router);

  if (!req.url.startsWith(environment.apiBase) || isAnonymous(req)) {
    return next(req);
  }

  const withToken = (token: string | null) =>
    token ? req.clone({ setHeaders: { Authorization: `Bearer ${token}` } }) : req;

  return next(withToken(auth.token)).pipe(
    catchError((error: HttpErrorResponse) => {
      if (error.status !== 401 || req.url.endsWith('/auth/logout')) {
        return throwError(() => error);
      }
      return auth.refresh().pipe(
        catchError((refreshError) => {
          router.navigate(['/sign-in']);
          return throwError(() => refreshError);
        }),
        switchMap((token) => next(withToken(token)))
      );
    })
  );
};
