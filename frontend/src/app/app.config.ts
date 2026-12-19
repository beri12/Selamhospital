import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { APP_INITIALIZER, ApplicationConfig, provideZoneChangeDetection } from '@angular/core';
import { provideAnimations } from '@angular/platform-browser/animations';
import { provideRouter, withComponentInputBinding } from '@angular/router';
import { firstValueFrom } from 'rxjs';
import { AuthService } from './core/auth/auth.service';
import { authInterceptor } from './core/auth/auth.interceptor';
import { apiInterceptor } from './core/http/api.interceptor';
import { routes } from './app.routes';

/** A reload restores the session from the refresh token before the first route is resolved. */
function restoreSession(auth: AuthService) {
  return () => firstValueFrom(auth.restore());
}

export const appConfig: ApplicationConfig = {
  providers: [
    provideZoneChangeDetection({ eventCoalescing: true }),
    provideRouter(routes, withComponentInputBinding()),
    provideHttpClient(withInterceptors([apiInterceptor, authInterceptor])),
    provideAnimations(),
    { provide: APP_INITIALIZER, multi: true, useFactory: restoreSession, deps: [AuthService] }
  ]
};
