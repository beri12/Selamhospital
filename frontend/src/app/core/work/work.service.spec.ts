import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { NotificationService } from '../../shared/components/notification.service';
import { AuthService } from '../auth/auth.service';
import { apiInterceptor } from '../http/api.interceptor';
import { NAV, opens } from '../navigation';
import { FacilityDirectory } from '../organization/facility-directory.service';
import { WorkService } from './work.service';

const DOCTOR = ['queue.call', 'triage.record', 'encounter.document', 'encounter.sign', 'order.place'];

function setUp(permissions: string[]) {
  const user = signal<any>({ userId: 'u1', facilityId: 'bole', roles: [], permissions, mfaEnrolmentOnly: false });
  TestBed.configureTestingModule({
    providers: [
      provideHttpClient(withInterceptors([apiInterceptor])), provideHttpClientTesting(),
      {
        provide: AuthService,
        useValue: {
          currentUser: user, facilityId: () => user()?.facilityId ?? null, isAuthenticated: () => !!user(),
          hasPermission: (p: string) => permissions.includes(p), hasRole: () => false
        }
      },
      {
        provide: FacilityDirectory,
        useValue: { settled: signal(true), byId: () => new Map([['bole', { timeZone: 'Africa/Addis_Ababa' }]]) }
      }
    ]
  });
  const work = TestBed.inject(WorkService);
  TestBed.tick();
  return { work, user, backend: TestBed.inject(HttpTestingController) };
}

const data = (value: unknown) => ({ success: true, data: value });

describe('WorkService', () => {
  it("asks a doctor's services only, and counts what they return", () => {
    const { work, backend } = setUp(DOCTOR);
    const asked = backend.match(() => true);
    const urls = asked.map((r) => r.request.url).sort();
    expect(urls).toEqual(['/api/v1/appointments/mine', '/api/v1/appointments/mine', '/api/v1/clinics', '/api/v1/encounters/mine',
      '/api/v1/lab/orders/to-review', '/api/v1/messages/conversations', '/api/v1/nursing/inpatients', '/api/v1/tasks', '/api/v1/tasks', '/api/v1/treatment-plans/mine']);

    const of = (url: string) => asked.find((r) => r.request.url === url)!;
    of('/api/v1/encounters/mine').flush(data([
      { id: 'e1', patientId: 'p1', status: 'IN_PROGRESS', startedAt: '2027-01-04T06:00:00Z' },
      { id: 'e2', patientId: 'p1', status: 'SIGNED', startedAt: '2027-01-03T06:00:00Z' }]));
    of('/api/v1/lab/orders/to-review').flush(data([
      { id: 'r1', patientId: 'p1', encounterId: 'e2', testName: 'Potassium', releasedAt: '2027-01-04T06:00:00Z', critical: true, abnormal: true }]));
    of('/api/v1/clinics').flush(data([{ id: 'c1', name: 'Outpatients' }]));
    backend.expectOne('/api/v1/clinics/c1/queue').flush(data({
      departmentId: 'c1', departmentName: 'Outpatients', servedToday: 4, tickets: [
        { id: 't1', number: '1', patientId: 'p2', status: 'WAITING', issuedAt: '2027-01-04T05:00:00Z' },
        { id: 't2', number: '2', patientId: 'p3', status: 'WAITING', triageLevel: 'RED', issuedAt: '2027-01-04T05:30:00Z' }]
    }));

    expect(work.waiting().map((t) => t.id)).toEqual(['t2', 't1']);
    expect(work.risks().map((r) => [r.level, r.patientId])).toEqual([['High', 'p3'], ['High', 'p1']]);
    expect(work.reminders().map((r) => r.text)).toEqual(['1 lab result to review', '1 consultation to sign']);
    expect(work.counter('/consultations')).toBe(2);
    expect(work.counter('/queue')).toBe(2);
    expect(work.unread()).toBe(2);
    work.markSeen();
    expect(work.unread()).toBe(0);
  });

  it('says a list failed, without a global notice and without an old count', () => {
    const { work, backend } = setUp(['pharmacy.dispense']);
    const notices = TestBed.inject(NotificationService);
    backend.expectOne((r) => r.url === '/api/v1/pharmacy/prescriptions').flush(data([{ id: 'x', patientId: 'p1', priority: 'ROUTINE', prescribedAt: '2027-01-04T05:00:00Z', toVerify: 1 }]));
    expect(work.counter('/pharmacy')).toBe(1);

    work.refresh();
    backend.expectOne((r) => r.url === '/api/v1/pharmacy/prescriptions').flush('', { status: 503, statusText: 'Down' });
    expect(work.prescriptions.failed()).toBe(true);
    expect(work.counter('/pharmacy')).toBe(0);
    expect(notices.current()).toEqual([]);
  });

  it('says who wrote and what is overdue, and never shows what a message says', () => {
    const { work, backend } = setUp([]);
    backend.expectOne('/api/v1/messages/conversations').flush(data([
      { id: 'c1', subject: null, direct: true, unread: 2, lastMessageAt: '2027-01-04T06:00:00Z',
        lastMessage: { seq: 7, body: 'HIV result is back' }, participants: [{ id: 'u1', fullName: 'Me' }, { id: 'u2', fullName: 'Hanna Girma' }] },
      { id: 'c2', subject: 'Rota', direct: false, unread: 0, lastMessageAt: '2027-01-03T06:00:00Z', lastMessage: { seq: 1, body: 'x' }, participants: [] }]));
    const task = (id: string, extra: object) => ({ id, title: id, priority: 'ROUTINE', status: 'OPEN', createdBy: 'u2', createdByName: 'Hanna Girma', createdAt: '2027-01-04T06:00:00Z', dueAt: null, patientId: null, ...extra });
    backend.expectOne((r) => r.params.get('view') === 'mine').flush(data([task('Late', { dueAt: '2020-01-01T00:00:00Z' }), task('Own', { createdBy: 'u1' })]));
    backend.expectOne((r) => r.params.get('view') === 'team').flush(data([task('Shared', {})]));

    expect(work.unreadMessages()).toBe(2);
    expect(work.counter('/tasks')).toBe(3);
    expect(work.notifications().map((n) => n.text)).toEqual(['Your task "Late" is overdue.', '2 new messages from Hanna Girma.', 'Waiting for your role: Shared.']);
    expect(work.notifications()[1].params).toEqual({ c: 'c1' });
    expect(work.reminders().map((r) => r.text)).toEqual(['1 task overdue']);
  });

  it('drops an answer that arrives after the person signed out', () => {
    const { work, user, backend } = setUp(['pharmacy.dispense']);
    const late = backend.expectOne((r) => r.url === '/api/v1/pharmacy/prescriptions');
    user.set(null);
    TestBed.tick();
    late.flush(data([{ id: 'x', patientId: 'p1' }]));
    expect(work.prescriptions.value()).toBeNull();
  });

  it('asks nothing for someone who may only set up an authenticator', () => {
    const { user, backend } = setUp([]);
    // What the previous, fully signed-in person asked for.
    backend.match(() => true);
    user.set({ userId: 'u2', facilityId: 'bole', roles: [], permissions: ['pharmacy.dispense'], mfaEnrolmentOnly: true });
    TestBed.tick();
    backend.expectNone(() => true);
  });
});

describe('NAV', () => {
  const seen = (permissions: string[]) =>
    NAV.filter((n) => opens(n, { hasRole: () => false, hasPermission: (p) => permissions.includes(p) })).map((n) => n.path);

  it('shows only the modules the permissions open', () => {
    expect(seen(['pharmacy.dispense'])).toEqual(['/home', '/messages', '/tasks', '/pharmacy', '/account/authenticator']);
    expect(seen(DOCTOR)).toEqual(['/home', '/messages', '/tasks', '/queue', '/consultations', '/treatment-plans', '/laboratory/examinations', '/account/authenticator']);
  });
});
