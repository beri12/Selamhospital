import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { ActivatedRoute, convertToParamMap, provideRouter } from '@angular/router';
import { AuthService } from '../../core/auth/auth.service';
import { FacilityDirectory } from '../../core/organization/facility-directory.service';
import { TriageComponent } from './triage.component';

function setUp() {
  TestBed.configureTestingModule({
    imports: [TriageComponent],
    providers: [
      provideHttpClient(), provideHttpClientTesting(), provideRouter([]),
      { provide: ActivatedRoute, useValue: { snapshot: { queryParamMap: convertToParamMap({ patient: 'p1', ticket: 't1', number: 'OPDGEN-004' }) } } },
      { provide: AuthService, useValue: { facilityId: signal('f1'), hasPermission: () => true } },
      { provide: FacilityDirectory, useValue: { byId: signal(new Map([['f1', { id: 'f1', timeZone: 'Africa/Addis_Ababa' }]])) } }
    ]
  });
  const fixture = TestBed.createComponent(TriageComponent);
  const backend = TestBed.inject(HttpTestingController);
  fixture.detectChanges();
  backend.expectOne('/api/v1/patients/summaries').flush({ success: true, data: [
    { id: 'p1', restricted: false, fullName: 'Almaz Bekele', medicalRecordNumber: 'BOLE-000123', sex: 'FEMALE', ageYears: 34 }] });
  backend.expectOne('/api/v1/triage?patientId=p1').flush({ success: true, data: [] });
  fixture.detectChanges();
  return { fixture, backend, el: fixture.nativeElement as HTMLElement };
}

describe('TriageComponent', () => {
  it('records the complaint, only the vitals measured, and the level the nurse chose', async () => {
    const { fixture, backend, el } = setUp();
    expect(el.textContent).toContain('Almaz Bekele');
    expect(el.textContent).toContain('Ticket OPDGEN-004');
    const submit = Array.from(el.querySelectorAll('button')).find((b) => b.textContent?.includes('Record triage'))!;
    expect(submit.disabled).withContext('no level chosen yet').toBeTrue();

    const c = fixture.componentInstance;
    c.complaint = ' Fever for three days ';
    c.vitals = { temperature: 39.2, pulse: 132 };
    c.level = 'ORANGE';
    c.save();
    const req = backend.expectOne('/api/v1/triage');
    expect(req.request.body).toEqual({
      patientId: 'p1', ticketId: 't1', appointmentId: undefined, chiefComplaint: 'Fever for three days',
      level: 'ORANGE', painScore: undefined, notes: undefined, vitals: { temperature: 39.2, pulse: 132 }
    });
    req.flush({ success: true, data: {
      id: 'a1', patientId: 'p1', ticketId: 't1', chiefComplaint: 'Fever for three days', level: 'ORANGE',
      adultBands: true, assessedBy: 'u1', assessedByName: 'Meron Tadesse', assessedAt: '2027-01-04T05:10:00Z',
      vitals: [{ kind: 'TEMPERATURE', value: 39.2, unit: '°C', flag: 'H' }, { kind: 'PULSE', value: 132, unit: '/min', flag: 'HH' }]
    } });
    backend.expectOne('/api/v1/triage?patientId=p1').flush({ success: true, data: [] });
    fixture.detectChanges();
    const text = el.textContent ?? '';
    expect(text).toContain('Recorded: Orange');
    expect(text).toContain('Temperature 39.2 °C (high)');
    expect(text).toContain('Pulse 132 /min (very high)');
    expect(text).toContain('08:10'); // clinic time
    expect(text).toContain('Meron Tadesse');
    backend.verify();
  });

  it('shows the service refusal next to the form', () => {
    const { fixture, backend, el } = setUp();
    const c = fixture.componentInstance;
    c.complaint = 'Cough';
    c.vitals = { systolic: 120 };
    c.level = 'GREEN';
    c.save();
    backend.expectOne('/api/v1/triage').flush(
      { success: false, error: { code: 'BLOOD_PRESSURE_INCOMPLETE', message: 'Record both the systolic and the diastolic pressure, or neither.' } },
      { status: 400, statusText: 'Bad Request' });
    fixture.detectChanges();
    expect(el.querySelector('[role=alert]')?.textContent).toContain('Record both the systolic');
    backend.verify();
  });
});
