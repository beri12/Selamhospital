import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ChangeDetectionStrategy, Component, Input } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { ActivatedRoute, convertToParamMap, provideRouter } from '@angular/router';
import { AuthService } from '../../core/auth/auth.service';
import { PlansPanelComponent } from '../plans/plans-panel.component';
import { NursingStationComponent } from './nursing-station.component';
import { WardChartComponent } from './ward-chart.component';

@Component({ changeDetection: ChangeDetectionStrategy.Eager, selector: 'selam-treatment-plans', template: '' })
class PlansPanelStub {
  @Input() patientId!: string;
}

const line = {
  orderId: 'o1', medicineCode: 'CEF1G', medicineName: 'Ceftriaxone 1 g injection', dose: '1 g', route: 'IV',
  frequency: 'Once a day', durationDays: 5, orderedByName: 'Dr Abebe', orderedAt: '2027-01-03T08:00:00Z',
  controlled: false, allergyWarning: null, lastGivenAt: null, administrations: []
};
const morphine = { ...line, orderId: 'o2', medicineCode: 'MORPH10', medicineName: 'Morphine 10 mg injection', dose: '5 mg', controlled: true };

function setUp(permissions: string[]) {
  TestBed.configureTestingModule({
    imports: [WardChartComponent, NursingStationComponent],
    providers: [
      provideRouter([]), provideHttpClient(), provideHttpClientTesting(),
      { provide: AuthService, useValue: { hasPermission: (p: string) => permissions.includes(p) } },
      { provide: ActivatedRoute, useValue: { snapshot: { paramMap: convertToParamMap({ patientId: 'p1' }) } } }
    ]
  });
  TestBed.overrideComponent(WardChartComponent, { remove: { imports: [PlansPanelComponent] }, add: { imports: [PlansPanelStub] } });
  return TestBed.inject(HttpTestingController);
}

function open(backend: HttpTestingController, mar: unknown[] = [line]) {
  const fixture = TestBed.createComponent(WardChartComponent);
  fixture.detectChanges();
  backend.expectOne('/api/v1/patients/summaries').flush({ success: true, data: [{ id: 'p1', restricted: false, fullName: 'Almaz Bekele' }] });
  backend.expectOne('/api/v1/nursing/patients/p1/observations').flush({ success: true, data: [] });
  backend.expectOne('/api/v1/nursing/patients/p1/medications').flush({ success: true, data: mar });
  fixture.detectChanges();
  return fixture;
}

function reload(backend: HttpTestingController, mar: unknown[] = [line], chart: unknown[] = []) {
  backend.expectOne('/api/v1/nursing/patients/p1/observations').flush({ success: true, data: chart });
  backend.expectOne('/api/v1/nursing/patients/p1/medications').flush({ success: true, data: mar });
}

describe('Ward chart', () => {
  it('records observations and says to escalate a high score', () => {
    const backend = setUp(['observation.record', 'medication.administer']);
    const fixture = open(backend);
    const c = fixture.componentInstance;
    Object.assign(c.obs, { respiratoryRate: 26, oxygenSaturation: 91, onOxygen: true, systolicBp: 88, heartRate: 132,
      consciousness: 'VOICE', temperature: 39.4 });
    c.record();
    const req = backend.expectOne('/api/v1/nursing/patients/p1/observations');
    expect(req.request.method).toBe('POST');
    expect(req.request.body.respiratoryRate).toBe(26);
    expect(req.request.body.observedAt).toBeTruthy();
    req.flush({ success: true, data: { id: 'ob1', observedAt: '2027-01-04T05:00:00Z', score: 19, risk: 'HIGH' } });
    reload(backend);
    fixture.detectChanges();
    const status = fixture.nativeElement.querySelector('[role=status]');
    expect(status.textContent).toContain('Early warning score 19');
    expect(status.textContent).toContain('Escalate');
    backend.verify();
  });

  it('keeps the dose key across a lost connection, and asks for a reason when the allergy check refuses', () => {
    const backend = setUp(['medication.administer']);
    const fixture = open(backend);
    const c = fixture.componentInstance;
    c.open(line as never, 'GIVEN');
    const key = c.forms['o1'].key;
    c.submit(line as never);
    backend.expectOne('/api/v1/nursing/patients/p1/administrations').error(new ProgressEvent('offline'), { status: 0 });
    expect(c.forms['o1'].key, 'a retry is the same dose').toBe(key);

    c.submit(line as never);
    const second = backend.expectOne('/api/v1/nursing/patients/p1/administrations');
    expect(second.request.body.idempotencyKey).toBe(key);
    expect(second.request.body.doseGiven).toBe('1 g');
    second.flush({ success: false, error: { code: 'ALLERGY_OVERRIDE_REQUIRED', message: 'This patient has a recorded anaphylaxis.' } },
      { status: 409, statusText: 'Conflict' });
    fixture.detectChanges();
    expect(c.forms['o1'].needs).toBe('ALLERGY_OVERRIDE_REQUIRED');
    expect(c.forms['o1'].key, 'a refused dose was not recorded').not.toBe(key);
    expect(fixture.nativeElement.textContent).toContain('Why give it despite the allergy');
    backend.verify();
  });

  it('records a dose not given only with a reason, and shows a controlled dose awaiting a witness', () => {
    const backend = setUp(['medication.administer']);
    const awaiting = { ...morphine, administrations: [{ id: 'a1', orderId: 'o2', outcome: 'GIVEN', status: 'AWAITING_WITNESS',
      doseGiven: '5 mg', administeredAt: '2027-01-04T05:00:00Z', controlled: true, recordedByName: 'Meron' }] };
    const fixture = open(backend, [line, awaiting]);
    const el: HTMLElement = fixture.nativeElement;
    expect(el.textContent).toContain('awaiting a second nurse');
    const c = fixture.componentInstance;
    c.open(line as never, 'NOT_GIVEN');
    fixture.detectChanges();
    const record = Array.from(el.querySelectorAll('button')).find((b) => b.textContent?.includes('Record as not given')) as HTMLButtonElement;
    expect(record.disabled).toBe(true);
    c.forms['o1'].notGivenReason = 'REFUSED';
    fixture.detectChanges();
    expect(record.disabled).toBe(false);

    (Array.from(el.querySelectorAll('button')).find((b) => b.textContent?.trim() === 'Witness') as HTMLButtonElement).click();
    backend.expectOne('/api/v1/nursing/administrations/a1/witness').flush({ success: true, data: { ...awaiting.administrations[0], status: 'WITNESSED' } });
    reload(backend, [line, awaiting]);
    backend.verify();
  });

  it('offers a doctor observations but not doses', () => {
    const backend = setUp(['observation.record', 'encounter.document']);
    const fixture = open(backend);
    const el: HTMLElement = fixture.nativeElement;
    expect(el.textContent).toContain('Record observations');
    expect(Array.from(el.querySelectorAll('button')).some((b) => b.textContent?.trim() === 'Give')).toBe(false);
    backend.verify();
  });
});

describe('Nursing station', () => {
  it('lists inpatients with their latest score, and says when none were taken', () => {
    const backend = setUp(['medication.administer']);
    const fixture = TestBed.createComponent(NursingStationComponent);
    fixture.detectChanges();
    backend.expectOne('/api/v1/nursing/inpatients').flush({ success: true, data: [
      { patientId: 'p1', admissionId: 'a1', since: '2027-01-03T08:00:00Z', latestScore: 9, latestRisk: 'HIGH', latestObservedAt: '2027-01-04T05:00:00Z', activeMedicines: 2 },
      { patientId: 'p2', admissionId: 'a2', since: '2027-01-04T01:00:00Z', latestScore: null, latestRisk: null, latestObservedAt: null, activeMedicines: 0 }
    ] });
    backend.expectOne('/api/v1/patients/summaries').flush({ success: true, data: [
      { id: 'p1', restricted: false, fullName: 'Almaz Bekele' }, { id: 'p2', restricted: true }] });
    fixture.detectChanges();
    const el: HTMLElement = fixture.nativeElement;
    expect(el.querySelector('[aria-label="Almaz Bekele"]')?.textContent).toContain('High: emergency response');
    expect(el.querySelector('[aria-label="Restricted patient"]')?.textContent).toContain('No observations this stay');
    backend.verify();
  });
});
