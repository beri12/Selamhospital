import { HttpContextToken, HttpErrorResponse, HttpInterceptorFn } from '@angular/common/http';
import { inject } from '@angular/core';
import { catchError, throwError } from 'rxjs';
import { NotificationService } from '../../shared/components/notification.service';
import { SyncQueueService } from '../sync-queue.service';
import { QuietLoads } from './quiet.service';
import { isAnonymous } from '../auth/auth.interceptor';

/**
 * Set on requests whose screen shows refusals and conflicts next to the form.
 * Server faults and the offline path are still reported here.
 */
export const SHOWS_OWN_ERRORS = new HttpContextToken<boolean>(() => false);

/**
 * Set on writes that only make sense now, such as calling the next patient or
 * taking a slot. They are not queued offline: replayed an hour later they would
 * call a patient who has left, or book a slot someone else was promised.
 */
export const LIVE_ONLY = new HttpContextToken<boolean>(() => false);

/**
 * One interceptor for correlation identifiers, error shaping and the offline
 * path. A write that fails because the link is down is queued rather than lost,
 * which is the behaviour the whole offline design rests on.
 */
export const apiInterceptor: HttpInterceptorFn = (req, next) => {
  const notifications = inject(NotificationService);
  const queue = inject(SyncQueueService);
  const quiet = inject(QuietLoads).active;

  const correlationId = crypto.randomUUID();
  const request = req.clone({
    setHeaders: {
      'X-Correlation-Id': correlationId,
      ...(req.method !== 'GET' ? { 'Idempotency-Key': correlationId } : {})
    }
  });

  return next(request).pipe(
    catchError((error: HttpErrorResponse) => {
      // Sign in screens show their own messages, and a sign in is never queued.
      if (isAnonymous(req) || quiet) {
        return throwError(() => error);
      }
      if (error.status === 0 && req.method !== 'GET' && req.context.get(LIVE_ONLY)) {
        notifications.error('The link is down, so this was not done. Try again when it returns.');
        return throwError(() => error);
      }
      if (error.status === 0 && req.method !== 'GET') {
        queue.enqueue(request);
        notifications.info('Saved on this workstation. It will sync when the link returns.');
        return throwError(() => error);
      }

      if (req.context.get(SHOWS_OWN_ERRORS) && error.status > 0 && error.status < 500) {
        return throwError(() => error);
      }

      const code = error.error?.error?.code;
      const message = error.error?.error?.message;

      if (error.status === 403) {
        notifications.error(message ?? 'You do not have access to this record.');
      } else if (error.status === 409 && code !== 'POSSIBLE_DUPLICATE') {
        notifications.warn(message ?? 'That action conflicts with the current state.');
      } else if (error.status >= 500) {
        notifications.error(`Something went wrong. Quote ${correlationId} to the support desk.`);
      }

      return throwError(() => error);
    })
  );
};
