import { HttpClient } from '@angular/common/http';
import { Injectable, computed, inject, signal } from '@angular/core';
import { Observable, catchError, finalize, map, of, shareReplay, switchMap, tap, throwError } from 'rxjs';
import { environment } from '../../../environments/environment';
import { ApiResponse } from '../../shared/models/api.models';

export interface SessionUser {
  userId: string;
  username: string;
  fullName: string;
  organizationId: string;
  facilityId: string | null;
  allowedFacilities: string[];
  roles: string[];
  permissions: string[];
  mfaEnrolled: boolean;
  sessionId: string;
  /** Nothing but setting up an authenticator is allowed until one is used. */
  mfaEnrolmentOnly: boolean;
  /** While a password alone is still accepted: when that ends. */
  mfaEnrolBy: string | null;
  breakGlass: boolean;
}

export interface TotpEnrolment {
  secret: string;
  otpauthUri: string;
}

export interface Credentials {
  organizationCode: string;
  username: string;
  password: string;
  totpCode?: string;
}

interface TokenResponse {
  accessToken: string;
  tokenType: string;
  expiresIn: number;
  accessTokenExpiresAt: string;
  refreshToken: string;
  refreshTokenExpiresAt: string;
  user: Omit<SessionUser, 'breakGlass'>;
}

/** Key in sessionStorage. Scoped to the tab, so closing it ends the session on this workstation. */
const REFRESH_KEY = 'selam.refresh';

/**
 * Session state for the workstation.
 *
 * The three checks that decide a clinical action are role, facility and care
 * relationship. The first two are answered here so the interface can hide what
 * a user cannot do. The server checks all three again, because hiding a button
 * is not a security control.
 *
 * The access token is held in memory only. The refresh token is kept in
 * sessionStorage so a reload does not sign a clinician out mid task; it rotates
 * on every use and is discarded on sign out and on the idle lock.
 */
@Injectable({ providedIn: 'root' })
export class AuthService {
  private readonly http = inject(HttpClient);
  private readonly base = `${environment.apiBase}/auth`;

  private readonly user = signal<SessionUser | null>(null);
  private accessToken: string | null = null;
  private refreshing$: Observable<string> | null = null;

  readonly currentUser = this.user.asReadonly();
  readonly isAuthenticated = computed(() => this.user() !== null);
  readonly facilityId = computed(() => this.user()?.facilityId ?? null);

  get token(): string | null {
    return this.accessToken;
  }

  login(credentials: Credentials): Observable<SessionUser> {
    return this.http
      .post<ApiResponse<TokenResponse>>(`${this.base}/login`, {
        ...credentials,
        totpCode: credentials.totpCode || undefined,
        deviceId: 'workstation'
      })
      .pipe(map((res) => this.accept(res.data)));
  }

  /** Sets a new password when sign in was refused with PASSWORD_CHANGE_REQUIRED. */
  changeExpiredPassword(organizationCode: string, username: string, currentPassword: string, newPassword: string): Observable<void> {
    return this.http
      .post<ApiResponse<void>>(`${this.base}/password/expired`, { organizationCode, username, currentPassword, newPassword })
      .pipe(map(() => undefined));
  }

  /**
   * Exchanges the stored refresh token for a new pair. Concurrent callers share
   * one request: a second use of the same refresh token would be treated as
   * theft and end the session.
   */
  refresh(): Observable<string> {
    const stored = sessionStorage.getItem(REFRESH_KEY);
    if (!stored) {
      return throwError(() => new Error('No session to refresh'));
    }
    if (!this.refreshing$) {
      this.refreshing$ = this.http
        .post<ApiResponse<TokenResponse>>(`${this.base}/refresh`, { refreshToken: stored })
        .pipe(
          map((res) => {
            this.accept(res.data);
            return res.data.accessToken;
          }),
          catchError((err) => {
            this.clear();
            return throwError(() => err);
          }),
          finalize(() => (this.refreshing$ = null)),
          shareReplay(1)
        );
    }
    return this.refreshing$;
  }

  /** Called at start up. Resolves to true when a stored session was restored. */
  restore(): Observable<boolean> {
    if (!sessionStorage.getItem(REFRESH_KEY)) return of(false);
    return this.refresh().pipe(
      map(() => true),
      catchError(() => of(false))
    );
  }

  /** Works at another assigned facility. The server issues a new token pair for it. */
  switchFacility(facilityId: string): Observable<SessionUser> {
    return this.http
      .post<ApiResponse<TokenResponse>>(`${this.base}/facility`, { facilityId })
      .pipe(map((res) => this.accept(res.data)));
  }

  /** Starts authenticator set-up: a new secret, shown once. */
  startTotp(): Observable<TotpEnrolment> {
    return this.http.post<ApiResponse<TotpEnrolment>>(`${this.base}/mfa/totp`, {}).pipe(map((res) => res.data));
  }

  /**
   * Confirms the authenticator with a code from it. The code proves this
   * session, so a refresh then brings the user's full access.
   */
  confirmTotp(code: string): Observable<SessionUser> {
    return this.http
      .post<ApiResponse<void>>(`${this.base}/mfa/totp/confirm`, { code })
      .pipe(switchMap(() => this.refresh()), map(() => this.user()!));
  }

  logout(): Observable<void> {
    const call = this.accessToken
      ? this.http.post<ApiResponse<void>>(`${this.base}/logout`, {}).pipe(
          map(() => undefined),
          catchError(() => of(undefined))
        )
      : of(undefined);
    return call.pipe(tap(() => this.clear()));
  }

  clear(): void {
    this.accessToken = null;
    sessionStorage.removeItem(REFRESH_KEY);
    this.user.set(null);
  }

  hasRole(...roles: string[]): boolean {
    const current = this.user();
    return current ? roles.some((r) => current.roles.includes(r)) : false;
  }

  hasPermission(permission: string): boolean {
    const current = this.user();
    return current ? current.permissions.includes('*') || current.permissions.includes(permission) : false;
  }

  canAccessFacility(facilityId: string): boolean {
    const current = this.user();
    if (!current) return false;
    return current.breakGlass || current.allowedFacilities.includes(facilityId);
  }

  /** Used to show the break glass banner, which stays visible for the whole session. */
  get isBreakGlass(): boolean {
    return this.user()?.breakGlass ?? false;
  }

  private accept(tokens: TokenResponse): SessionUser {
    this.accessToken = tokens.accessToken;
    sessionStorage.setItem(REFRESH_KEY, tokens.refreshToken);
    const user: SessionUser = { ...tokens.user, breakGlass: false };
    this.user.set(user);
    return user;
  }
}
