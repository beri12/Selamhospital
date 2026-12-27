import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ChangeDetectionStrategy, Component, Input, signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { ActivatedRoute, Router, convertToParamMap, provideRouter } from '@angular/router';
import { AuthService } from '../../core/auth/auth.service';
import { FacilityDirectory } from '../../core/organization/facility-directory.service';
import { ConsultationComponent } from './consultation.component';
import { Encounter } from './consultation.models';
import { LabOrdersPanelComponent } from '../laboratory/lab-orders-panel.component';
import { PrescriptionsPanelComponent } from '../pharmacy/prescriptions-panel.component';
import { PlansPanelComponent } from '../plans/plans-panel.component';
import { ImagingPanelComponent } from '../radiology/imaging-panel.component';

/** The laboratory, imaging and prescription panels have their own specs; here they only have to be placed with the encounter. */
@Component({ changeDetection: ChangeDetectionStrategy.Eager, selector: 'selam-lab-orders', standalone: true, template: '' })
class LabPanelStub {
  @Input() encounterId!: string;
  @Input() open = false;
  @Input() zone: string | undefined;
}

@Component({ changeDetection: ChangeDetectionStrategy.Eager, selector: 'selam-imaging-orders', standalone: true, template: '' })
class ImagingPanelStub {
  @Input() encounterId!: string;
  @Input() open = false;
  @Input() zone: string | undefined;
}

@Component({ changeDetection: ChangeDetectionStrategy.Eager, selector: 'selam-prescriptions', standalone: true, template: '' })
class PrescriptionsPanelStub {
  @Input() encounterId!: string;
  @Input() open = false;
  @Input() zone: string | undefined;
}

@Component({ changeDetection: ChangeDetectionStrategy.Eager, selector: 'selam-treatment-plans', standalone: true, template: '' })
class PlansPanelStub {
  @Input() patientId!: string;
  @Input() encounterId?: string;
}

const ME = 'u-dawit';

function encounter(over: Partial<Encounter> = {}): Encounter {
  return {
    id: 'e1', patientId: 'p1', ticketId: 't1', encounterType: 'OUTPATIENT', status: 'IN_PROGRESS',
    clinicianId: ME, clinicianName: 'Dr Dawit Haile', startedAt: '2027-01-04T06:00:00Z',
    triage: {
      id: 'a1', patientId: 'p1', chiefComplaint: 'Chest tightness', level: 'ORANGE', adultBands: true,
      assessedBy: 'n1', assessedByName: 'Meron Tadesse', assessedAt: '2027-01-04T05:10:00Z',
      vitals: [{ kind: 'PULSE', value: 118, unit: '/min', flag: 'HH' }]
    },
    notes: [], addenda: [], diagnoses: [], vitals: [], ...over
  };
}

function setUp(route: { id?: string; query?: Record<string, string> }, permissions = ['encounter.sign', 'encounter.document']) {
  TestBed.configureTestingModule({
    imports: [ConsultationComponent],
    providers: [
      provideHttpClient(), provideHttpClientTesting(), provideRouter([]),
      { provide: ActivatedRoute, useValue: { snapshot: {
        paramMap: convertToParamMap(route.id ? { encounterId: route.id } : {}),
        queryParamMap: convertToParamMap(route.query ?? {}) } } },
      { provide: AuthService, useValue: { facilityId: signal('f1'), currentUser: signal({ userId: ME }),
        hasPermission: (p: string) => permissions.includes(p) } },
      { provide: FacilityDirectory, useValue: { byId: signal(new Map([['f1', { id: 'f1', timeZone: 'Africa/Addis_Ababa' }]])) } }
    ]
  });
  TestBed.overrideComponent(ConsultationComponent, {
    remove: { imports: [LabOrdersPanelComponent, ImagingPanelComponent, PrescriptionsPanelComponent, PlansPanelComponent] },
    add: { imports: [LabPanelStub, ImagingPanelStub, PrescriptionsPanelStub, PlansPanelStub] }
  });
  const router = TestBed.inject(Router);
  const navigate = vi.spyOn(router, 'navigate').mockResolvedValue(true);
  const fixture = TestBed.createComponent(ConsultationComponent);
  const backend = TestBed.inject(HttpTestingController);
  fixture.detectChanges();
  return { fixture, backend, navigate, el: fixture.nativeElement as HTMLElement, c: fixture.componentInstance };
}

function flushSide(backend: HttpTestingController) {
  backend.expectOne('/api/v1/patients/summaries').flush({ success: true, data: [
    { id: 'p1', restricted: false, fullName: 'Yonas Bekele Worku', medicalRecordNumber: 'BOLE-000002', sex: 'MALE', ageYears: 47 }] });
  backend.expectOne('/api/v1/encounters?patientId=p1').flush({ success: true, data: [] });
}

const button = (el: HTMLElement, text: string) =>
  Array.from(el.querySelectorAll('button')).find((b) => b.textContent?.trim() === text)!;

describe('ConsultationComponent', () => {
  it('opens the consultation for the queue ticket, gives it its own address, and shows the triage', () => {
    const { fixture, backend, navigate, el } = setUp({ query: { patient: 'p1', ticket: 't1', number: 'OPDGEN-002' } });
    const start = backend.expectOne('/api/v1/encounters');
    expect(start.request.method).toBe('POST');
    expect(start.request.body).toEqual({ patientId: 'p1', ticketId: 't1', appointmentId: undefined });
    start.flush({ success: true, data: encounter() });
    flushSide(backend);
    fixture.detectChanges();
    expect(navigate).toHaveBeenCalledWith(['/consultation', 'e1'], { replaceUrl: true });
    const text = el.textContent ?? '';
    expect(text).toContain('Yonas Bekele Worku');
    expect(text).toContain('Chest tightness');
    expect(text).toContain('Pulse 118 /min (very high)');
    expect(text).toContain('Triage Mon 4 Jan, 08:10'); // clinic time
    backend.verify();
  });

  it('saves a section against the version it was written from, and keeps the text when someone saved first', () => {
    const history = { id: 'n1', section: 'HISTORY' as const, content: 'Tight chest since 06:00', version: 1,
      authorId: ME, authorName: 'Dr Dawit Haile', writtenAt: '2027-01-04T06:05:00Z' };
    const { fixture, backend, el, c } = setUp({ id: 'e1' });
    backend.expectOne('/api/v1/encounters/e1').flush({ success: true, data: encounter({ notes: [history] }) });
    flushSide(backend);
    fixture.detectChanges();

    c.state.HISTORY.draft = 'Tight chest since 06:00. Smoker.';
    fixture.detectChanges();
    expect(el.textContent).toContain('Not saved');
    button(el, 'Save history').click();
    const save = backend.expectOne('/api/v1/encounters/e1/notes');
    expect(save.request.method).toBe('PUT');
    expect(save.request.body).toEqual({ section: 'HISTORY', content: 'Tight chest since 06:00. Smoker.', replaces: 'n1' });
    save.flush({ success: false, error: { code: 'NOTE_CHANGED', message: 'Someone saved this section after you opened it.' } },
      { status: 409, statusText: 'Conflict' });
    const theirs = { ...history, id: 'n2', version: 2, content: 'Tight chest, radiates to left arm', authorName: 'Meron Tadesse',
      supersedesId: 'n1' };
    backend.expectOne('/api/v1/encounters/e1').flush({ success: true, data: encounter({ notes: [theirs] }) });
    fixture.detectChanges();
    expect(c.state.HISTORY.draft, 'the writer keeps their text').toBe('Tight chest since 06:00. Smoker.');
    expect(el.textContent).toContain('Meron Tadesse saved this section');
    expect(el.textContent).toContain('radiates to left arm');

    c.state.HISTORY.draft = 'Tight chest, radiates to left arm. Smoker.';
    button(el, 'Save history').click();
    const again = backend.expectOne('/api/v1/encounters/e1/notes');
    expect(again.request.body.replaces, 'now knowingly replacing their version').toBe('n2');
    again.flush({ success: true, data: encounter({ notes: [{ ...theirs, id: 'n3', version: 3, content: 'Tight chest, radiates to left arm. Smoker.' }] }) });
    fixture.detectChanges();
    expect(el.textContent).toContain('Saved, version 3');
    expect(el.textContent).not.toContain('Not saved');
    backend.verify();
  });

  it('signs only after the doctor confirms and nothing is left unsaved; then only addenda', () => {
    const { fixture, backend, el, c } = setUp({ id: 'e1' });
    const dx = { id: 'd1', codingSystem: 'ICD-11' as const, code: 'BA00', name: 'Essential hypertension', rank: 'PRIMARY' as const,
      recordedBy: ME, recordedAt: '2027-01-04T06:10:00Z' };
    backend.expectOne('/api/v1/encounters/e1').flush({ success: true, data: encounter({ diagnoses: [dx] }) });
    flushSide(backend);
    fixture.detectChanges();

    const sign = () => button(el, 'Sign consultation');
    expect(sign().disabled, 'not confirmed').toBe(true);
    c.confirmSign = true;
    c.state.PLAN.draft = 'Amlodipine, review in two weeks';
    fixture.detectChanges();
    expect(sign().disabled, 'plan not saved').toBe(true);
    expect(el.textContent).toContain('Save or clear your changes to plan first.');
    c.state.PLAN.draft = '';
    fixture.detectChanges();
    expect(sign().disabled).toBe(false);
    sign().click();
    const req = backend.expectOne('/api/v1/encounters/e1/sign');
    expect(req.request.body).toEqual({ confirmed: true });
    req.flush({ success: true, data: encounter({ status: 'SIGNED', signedAt: '2027-01-04T06:30:00Z', signedByName: 'Dr Dawit Haile', diagnoses: [dx] }) });
    backend.expectOne('/api/v1/encounters?patientId=p1').flush({ success: true, data: [] });
    fixture.detectChanges();

    const text = el.textContent ?? '';
    expect(text).toContain('Signed Mon 4 Jan, 09:30 by Dr Dawit Haile');
    expect(el.querySelector('textarea[aria-label="History"]'), 'no editing after signing').toBeNull();
    expect(button(el, 'Withdraw')).toBeUndefined();
    expect(button(el, 'Add addendum')).toBeDefined();
    backend.verify();
  });

  it('leaves signing to the doctor who opened the consultation', () => {
    const { fixture, backend, el } = setUp({ id: 'e1' });
    backend.expectOne('/api/v1/encounters/e1').flush({ success: true, data: encounter({ clinicianId: 'someone-else' }) });
    flushSide(backend);
    fixture.detectChanges();
    expect(button(el, 'Sign consultation')).toBeUndefined();
    expect(el.textContent).toContain('Dr Dawit Haile signs this consultation.');
    backend.verify();
  });

  it('says where the open consultation is when the patient already has one', () => {
    const { fixture, backend, el } = setUp({ query: { patient: 'p1', ticket: 't9' } });
    backend.expectOne('/api/v1/encounters').flush(
      { success: false, error: { code: 'ENCOUNTER_OPEN', message: 'This patient already has an open consultation here.' } },
      { status: 409, statusText: 'Conflict' });
    backend.expectOne('/api/v1/patients/summaries').flush({ success: true, data: [] });
    backend.expectOne('/api/v1/encounters?patientId=p1').flush({ success: true, data: [
      { id: 'e0', encounterType: 'OUTPATIENT', status: 'IN_PROGRESS', clinicianName: 'Dr Hanna Girma', startedAt: '2027-01-03T07:00:00Z' }] });
    fixture.detectChanges();
    expect(el.querySelector('[role=alert]')?.textContent).toContain('It is listed below.');
    expect(el.querySelector('a[href="/consultation/e0"]')).not.toBeNull();
    backend.verify();
  });
});
