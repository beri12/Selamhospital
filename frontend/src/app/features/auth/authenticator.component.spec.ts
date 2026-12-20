import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { AuthService } from '../../core/auth/auth.service';
import { permissionGuard } from '../../core/auth/role.guard';
import { AuthenticatorComponent } from './authenticator.component';

const restricted = {
  userId: 'u1', username: 'nurse.almaz', fullName: 'Almaz Bekele', organizationId: 'o1', facilityId: 'f1',
  allowedFacilities: ['f1'], roles: [], permissions: [], mfaEnrolled: false, sessionId: 's1',
  mfaEnrolmentOnly: true, mfaEnrolBy: '2026-12-01T00:00:00Z'
};

function tokens(user: object) {
  return {
    success: true,
    data: { accessToken: 'a', tokenType: 'Bearer', expiresIn: 900, accessTokenExpiresAt: '',
            refreshToken: 'r2', refreshTokenExpiresAt: '', user }
  };
}

describe('AuthenticatorComponent', () => {
  let backend: HttpTestingController;
  let auth: AuthService;

  beforeEach(() => {
    sessionStorage.clear();
    TestBed.configureTestingModule({
      imports: [AuthenticatorComponent],
      providers: [provideRouter([]), provideHttpClient(), provideHttpClientTesting()]
    });
    backend = TestBed.inject(HttpTestingController);
    auth = TestBed.inject(AuthService);
    auth.login({ organizationCode: 'SELAM', username: 'nurse.almaz', password: 'pw' }).subscribe();
    backend.expectOne('/api/v1/auth/login').flush(tokens(restricted));
  });

  afterEach(() => backend.verify());

  it('sends a user who may only enrol to the set-up, from any screen', () => {
    const router = TestBed.inject(Router);
    const result = TestBed.runInInjectionContext(() =>
      permissionGuard('patient.read')({} as never, { url: '/reception' } as never));
    expect(router.serializeUrl(result as never)).toBe('/account/authenticator');
  });

  it('shows the key, confirms the code and then has the full access', () => {
    const navigate = spyOn(TestBed.inject(Router), 'navigateByUrl').and.resolveTo(true);
    const fixture = TestBed.createComponent(AuthenticatorComponent);
    fixture.detectChanges();
    const el: HTMLElement = fixture.nativeElement;
    expect(el.textContent).toContain('Nothing else opens until it is set up');

    (el.querySelector('button') as HTMLButtonElement).click();
    backend.expectOne('/api/v1/auth/mfa/totp').flush({ success: true, data: {
      secret: 'JBSWY3DPEHPK3PXPJBSW', otpauthUri: 'otpauth://totp/x' } });
    fixture.detectChanges();
    expect(el.querySelector('[aria-label="Set-up key"]')!.textContent).toContain('JBSW Y3DP EHPK 3PXP JBSW');

    const confirm = Array.from(el.querySelectorAll('button')).find((b) => b.textContent!.includes('Confirm'))!;
    expect(confirm.disabled).withContext('needs six digits').toBeTrue();
    fixture.componentInstance.code = '123456';
    fixture.detectChanges();
    confirm.click();
    const req = backend.expectOne('/api/v1/auth/mfa/totp/confirm');
    expect(req.request.body).toEqual({ code: '123456' });
    req.flush({ success: true, data: null });
    backend.expectOne('/api/v1/auth/refresh').flush(tokens({
      ...restricted, roles: ['NURSE'], permissions: ['triage.record'], mfaEnrolled: true,
      mfaEnrolmentOnly: false, mfaEnrolBy: null }));
    expect(auth.currentUser()!.mfaEnrolmentOnly).toBeFalse();
    expect(auth.hasPermission('triage.record')).toBeTrue();
    expect(navigate).toHaveBeenCalledWith('/queue');
  });
});
