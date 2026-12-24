import { HttpClient, provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { AuthService } from './auth.service';
import { authInterceptor } from './auth.interceptor';

const user = {
  userId: 'u1', username: 'abebe', fullName: 'Test User', organizationId: 'o1', facilityId: 'f1',
  allowedFacilities: ['f1'], roles: ['RECEPTIONIST'], permissions: ['patient.register'],
  mfaEnrolled: false, sessionId: 's1', mfaEnrolmentOnly: false, mfaEnrolBy: null
};

function tokens(access: string, refresh: string) {
  return {
    success: true,
    data: {
      accessToken: access, tokenType: 'Bearer', expiresIn: 900, accessTokenExpiresAt: '',
      refreshToken: refresh, refreshTokenExpiresAt: '', user
    }
  };
}

describe('AuthService and authInterceptor', () => {
  let auth: AuthService;
  let http: HttpClient;
  let backend: HttpTestingController;

  beforeEach(() => {
    sessionStorage.clear();
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        provideHttpClient(withInterceptors([authInterceptor])),
        provideHttpClientTesting()
      ]
    });
    auth = TestBed.inject(AuthService);
    http = TestBed.inject(HttpClient);
    backend = TestBed.inject(HttpTestingController);
  });

  afterEach(() => backend.verify());

  it('signs in, keeps the access token in memory and the refresh token for the tab', () => {
    auth.login({ organizationCode: 'SELAM', username: 'abebe', password: 'pw' }).subscribe();
    const req = backend.expectOne('/api/v1/auth/login');
    expect(req.request.headers.has('Authorization')).toBe(false);
    expect(req.request.body.totpCode).toBeUndefined();
    req.flush(tokens('a1', 'r1'));

    expect(auth.isAuthenticated()).toBe(true);
    expect(auth.token).toBe('a1');
    expect(sessionStorage.getItem('selam.refresh')).toBe('r1');
    expect(auth.hasPermission('patient.register')).toBe(true);
    expect(auth.hasPermission('billing.collect')).toBe(false);
  });

  it('adds the bearer token to platform calls only', () => {
    auth.login({ organizationCode: 'SELAM', username: 'abebe', password: 'pw' }).subscribe();
    backend.expectOne('/api/v1/auth/login').flush(tokens('a1', 'r1'));

    http.get('/api/v1/patients').subscribe();
    http.get('https://elsewhere.example/x').subscribe();
    expect(backend.expectOne('/api/v1/patients').request.headers.get('Authorization')).toBe('Bearer a1');
    expect(backend.expectOne('https://elsewhere.example/x').request.headers.has('Authorization')).toBe(false);
  });

  it('refreshes once on 401, shares the refresh between concurrent calls and retries', () => {
    auth.login({ organizationCode: 'SELAM', username: 'abebe', password: 'pw' }).subscribe();
    backend.expectOne('/api/v1/auth/login').flush(tokens('a1', 'r1'));

    const results: unknown[] = [];
    http.get('/api/v1/a').subscribe((r) => results.push(r));
    http.get('/api/v1/b').subscribe((r) => results.push(r));
    backend.expectOne('/api/v1/a').flush({}, { status: 401, statusText: 'Unauthorized' });
    backend.expectOne('/api/v1/b').flush({}, { status: 401, statusText: 'Unauthorized' });

    const refresh = backend.expectOne('/api/v1/auth/refresh');
    expect(refresh.request.body.refreshToken).toBe('r1');
    refresh.flush(tokens('a2', 'r2'));

    const retryA = backend.expectOne('/api/v1/a');
    const retryB = backend.expectOne('/api/v1/b');
    expect(retryA.request.headers.get('Authorization')).toBe('Bearer a2');
    retryA.flush({ ok: 'a' });
    retryB.flush({ ok: 'b' });
    expect(results.length).toBe(2);
    expect(sessionStorage.getItem('selam.refresh')).toBe('r2');
  });

  it('clears the session when the refresh is refused and sends the user to sign in', () => {
    const navigate = vi.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
    auth.login({ organizationCode: 'SELAM', username: 'abebe', password: 'pw' }).subscribe();
    backend.expectOne('/api/v1/auth/login').flush(tokens('a1', 'r1'));

    let failed = false;
    http.get('/api/v1/a').subscribe({ error: () => (failed = true) });
    backend.expectOne('/api/v1/a').flush({}, { status: 401, statusText: 'Unauthorized' });
    backend.expectOne('/api/v1/auth/refresh').flush({}, { status: 401, statusText: 'Unauthorized' });

    expect(failed).toBe(true);
    expect(navigate).toHaveBeenCalledWith(['/sign-in']);
    expect(auth.isAuthenticated()).toBe(false);
    expect(sessionStorage.getItem('selam.refresh')).toBeNull();
  });

  it('does not try to refresh a refused sign in', () => {
    let code: string | undefined;
    auth.login({ organizationCode: 'SELAM', username: 'abebe', password: 'pw' })
      .subscribe({ error: (e) => (code = e.error.error.code) });
    backend.expectOne('/api/v1/auth/login')
      .flush({ success: false, error: { code: 'MFA_REQUIRED', message: 'x' } }, { status: 401, statusText: 'Unauthorized' });
    expect(code).toBe('MFA_REQUIRED');
    backend.expectNone('/api/v1/auth/refresh');
  });

  it('switches facility with new tokens for the same session', () => {
    auth.login({ organizationCode: 'SELAM', username: 'abebe', password: 'pw' }).subscribe();
    backend.expectOne('/api/v1/auth/login').flush(tokens('a1', 'r1'));

    auth.switchFacility('f2').subscribe();
    const req = backend.expectOne('/api/v1/auth/facility');
    expect(req.request.headers.get('Authorization')).toBe('Bearer a1');
    expect(req.request.body).toEqual({ facilityId: 'f2' });
    const moved = tokens('a2', 'r2');
    moved.data.user = { ...user, facilityId: 'f2', allowedFacilities: ['f1', 'f2'] };
    req.flush(moved);

    expect(auth.facilityId()).toBe('f2');
    expect(auth.token).toBe('a2');
    expect(sessionStorage.getItem('selam.refresh')).toBe('r2');
  });

  it('signs out on the server and forgets the tokens', () => {
    auth.login({ organizationCode: 'SELAM', username: 'abebe', password: 'pw' }).subscribe();
    backend.expectOne('/api/v1/auth/login').flush(tokens('a1', 'r1'));

    auth.logout().subscribe();
    const req = backend.expectOne('/api/v1/auth/logout');
    expect(req.request.headers.get('Authorization')).toBe('Bearer a1');
    req.flush({ success: true });
    expect(auth.isAuthenticated()).toBe(false);
    expect(sessionStorage.getItem('selam.refresh')).toBeNull();
  });
});
