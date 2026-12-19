import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed, fakeAsync, tick, discardPeriodicTasks } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { Subject } from 'rxjs';
import { AuthService } from '../../core/auth/auth.service';
import { QueueStreamService } from '../appointments/queue-stream.service';
import { QueueBoardComponent } from './queue-board.component';

const board = {
  departmentId: 'd1', departmentName: 'General outpatient', date: '2027-01-04', timeZone: 'Africa/Addis_Ababa', servedToday: 3,
  tickets: [
    { id: 't1', number: 'OPDGEN-002', patientId: 'p1', triageLevel: 'RED', status: 'WAITING', issuedAt: '2027-01-04T05:10:00Z' },
    { id: 't2', number: 'OPDGEN-001', patientId: 'p2', status: 'CALLED', issuedAt: '2027-01-04T05:00:00Z', room: 'R4' }
  ]
};

function setUp(permissions: string[]) {
  localStorage.clear();
  const stream = new Subject<'ready' | 'changed' | 'down'>();
  TestBed.configureTestingModule({
    imports: [QueueBoardComponent],
    providers: [
      provideHttpClient(), provideHttpClientTesting(), provideRouter([]),
      { provide: AuthService, useValue: { hasPermission: (p: string) => permissions.includes(p), token: 'a1' } },
      { provide: QueueStreamService, useValue: { watch: () => stream } }
    ]
  });
  const fixture = TestBed.createComponent(QueueBoardComponent);
  const backend = TestBed.inject(HttpTestingController);
  fixture.detectChanges();
  backend.expectOne('/api/v1/clinics').flush({ success: true, data: [{ id: 'd1', code: 'OPD-GEN', name: 'General outpatient' }] });
  backend.expectOne('/api/v1/clinics/d1/queue').flush({ success: true, data: board });
  const names = backend.expectOne('/api/v1/patients/summaries');
  expect(names.request.body).toEqual({ ids: ['p1', 'p2'] });
  names.flush({ success: true, data: [
    { id: 'p1', restricted: false, fullName: 'Almaz Bekele', medicalRecordNumber: 'BOLE-000123', ageYears: 34 },
    { id: 'p2', restricted: true }
  ] });
  fixture.detectChanges();
  return { fixture, backend, stream, text: () => (fixture.nativeElement as HTMLElement).textContent ?? '' };
}

describe('QueueBoardComponent', () => {
  it('shows the board in the order given, with names, and a restricted record without its name', () => {
    const { text, backend } = setUp(['queue.call']);
    const rows = text();
    expect(rows).toContain('Almaz Bekele');
    expect(rows).toContain('BOLE-000123');
    expect(rows).toContain('Restricted record');
    expect(rows.indexOf('OPDGEN-002')).toBeLessThan(rows.indexOf('OPDGEN-001'));
    expect(rows).toContain('1 waiting · 3 seen today');
    expect(rows).toContain('08:10'); // 05:10Z in clinic time, wherever the browser is
    backend.verify();
  });

  it('calls the next patient to the room the user set, then reloads', () => {
    const { fixture, backend } = setUp(['queue.call']);
    fixture.componentInstance.setRoom('R7');
    const button = Array.from((fixture.nativeElement as HTMLElement).querySelectorAll('button'))
      .find((b) => b.textContent?.includes('Call next patient'))!;
    button.click();
    const call = backend.expectOne('/api/v1/clinics/d1/queue/call-next');
    expect(call.request.body).toEqual({ room: 'R7' });
    call.flush({ success: true, data: board.tickets[0] });
    backend.expectOne('/api/v1/clinics/d1/queue').flush({ success: true, data: board });
    backend.verify();
  });

  it('shows only what the user may do: a receptionist adds walk-ins but does not call', () => {
    const { text, backend } = setUp(['queue.manage']);
    expect(text()).toContain('Add a walk-in');
    expect(text()).not.toContain('Call next patient');
    expect(text()).toContain('Left');
    backend.verify();
  });

  it('sends a nurse to the triage form for the ticket, and shows the level once recorded', () => {
    const { fixture, backend } = setUp(['triage.record']);
    const links = Array.from((fixture.nativeElement as HTMLElement).querySelectorAll('a'));
    const reassess = links.find((a) => a.getAttribute('aria-label') === 'Triage ticket OPDGEN-002')!;
    expect(reassess.textContent?.trim()).toBe('Reassess');
    const href = links.find((a) => a.getAttribute('aria-label') === 'Triage ticket OPDGEN-001')!.getAttribute('href')!;
    expect(href).toContain('/triage?');
    expect(href).toContain('patient=p2');
    expect(href).toContain('ticket=t2');
    expect((fixture.nativeElement as HTMLElement).textContent).toContain('Red');
    backend.verify();
  });

  it('offers doctors a consultation for called and in-room tickets only', () => {
    const { fixture, backend } = setUp(['queue.call', 'encounter.sign']);
    const links = Array.from((fixture.nativeElement as HTMLElement).querySelectorAll('a'));
    expect(links.some((a) => a.getAttribute('aria-label') === 'Consult ticket OPDGEN-002')).withContext('waiting').toBeFalse();
    const consult = links.find((a) => a.getAttribute('aria-label') === 'Consult ticket OPDGEN-001')!;
    expect(consult.getAttribute('href')).toContain('/consultation?');
    expect(consult.getAttribute('href')).toContain('ticket=t2');
    backend.verify();
  });

  it('does not offer a consultation without the right to sign one', () => {
    const { fixture, backend } = setUp(['queue.call', 'encounter.document']);
    const links = Array.from((fixture.nativeElement as HTMLElement).querySelectorAll('a'));
    expect(links.some((a) => (a.getAttribute('aria-label') ?? '').startsWith('Consult'))).toBeFalse();
    backend.verify();
  });

  it('reloads the board when the stream says the queue moved', fakeAsync(() => {
    const { stream, backend, fixture } = setUp(['triage.record']);
    stream.next('changed');
    tick(300);
    backend.expectOne('/api/v1/clinics/d1/queue').flush({ success: true, data: board });
    stream.next('down');
    fixture.detectChanges();
    expect((fixture.nativeElement as HTMLElement).textContent).toContain('Reconnecting');
    backend.verify();
    discardPeriodicTasks();
  }));
});
