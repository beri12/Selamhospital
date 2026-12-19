import { Injectable, computed, signal } from '@angular/core';

export interface SessionUser {
  userId: string;
  fullName: string;
  organizationId: string;
  facilityId: string;
  allowedFacilities: string[];
  roles: string[];
  breakGlass: boolean;
}

/**
 * Session state for the workstation.
 *
 * The three checks that decide a clinical action are role, facility and care
 * relationship. The first two are answered here so the interface can hide what
 * a user cannot do. The server checks all three again, because hiding a button
 * is not a security control.
 */
@Injectable({ providedIn: 'root' })
export class AuthService {
  private readonly user = signal<SessionUser | null>(null);

  readonly currentUser = this.user.asReadonly();
  readonly isAuthenticated = computed(() => this.user() !== null);
  readonly facilityId = computed(() => this.user()?.facilityId ?? null);

  setSession(user: SessionUser): void {
    this.user.set(user);
  }

  clear(): void {
    this.user.set(null);
  }

  hasRole(...roles: string[]): boolean {
    const current = this.user();
    return current ? roles.some((r) => current.roles.includes(r)) : false;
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
}
