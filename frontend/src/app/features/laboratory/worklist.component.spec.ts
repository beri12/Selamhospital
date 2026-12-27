import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { AuthService } from '../../core/auth/auth.service';
import { FacilityDirectory } from '../../core/organization/facility-directory.service';
import { LabOrder } from './laboratory.models';
import { WorklistComponent } from './worklist.component';

const TEST = { id: 't-hb', code: 'HB', name: 'Haemoglobin', specimenType: 'EDTA whole blood', department: 'Haematology',
  turnaroundMinutes: 60, active: true, version: 0,
  analytes: [{ code: 'HGB', name: 'Haemoglobin', resultType: 'NUMERIC', unit: 'g/dL', decimals: 1, ranges: [] }] };

function order(over: Partial<LabOrder> = {}): LabOrder {
  return {
    id: 'l1', clinicalOrderId: 'c1', encounterId: 'e1', patientId: 'p1', testId: 't-hb', testCode: 'HB',
    testName: 'Haemoglobin', specimenType: 'EDTA whole blood', priority: 'STAT', status: 'RECEIVED', refusedReason: null,
    orderedAt: '2027-01-04T06:00:00Z', orderingClinicianName: 'Dr Dawit', releasedAt: null, amended: false,
    awaitingReview: false, reviewedByName: null, reviewedAt: null, pendingEntry: false, criticalPending: false,
    clinicalIndication: null, instructions: null, container: null, collectionInstructions: null, samples: [{ id: 's1', barcode: 'BOLE27010400015', specimenType: 'EDTA whole blood', status: 'RECEIVED',
      collectedAt: '2027-01-04T06:10:00Z', collectedByName: 'Tigist', receivedAt: '2027-01-04T06:20:00Z',
      receivedByName: 'Dawit', rejectionReason: null, rejectedAt: null, identityConfirmedBy: 'PATIENT', identityConfirmedByName: null, identityChecks: 'CARD',
      condition: 'GOOD', conditionNote: null }], collectionProblems: [],
    results: [], ...over
  };
}

function setUp(permissions: string[]) {
  TestBed.configureTestingModule({
    imports: [WorklistComponent],
    providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([]),
      { provide: AuthService, useValue: { facilityId: signal('f1'), hasPermission: (p: string) => permissions.includes(p) } },
      { provide: FacilityDirectory, useValue: { byId: signal(new Map([['f1', { id: 'f1', timeZone: 'Africa/Addis_Ababa' }]])) } }]
  });
  const fixture = TestBed.createComponent(WorklistComponent);
  fixture.detectChanges();
  return { fixture, backend: TestBed.inject(HttpTestingController), el: fixture.nativeElement as HTMLElement, c: fixture.componentInstance };
}

const tabs = (el: HTMLElement) => Array.from(el.querySelectorAll('[role=tab]')).map((t) => t.textContent?.trim());
const button = (el: HTMLElement, text: string) =>
  Array.from(el.querySelectorAll('button')).find((b) => b.textContent?.trim() === text) as HTMLButtonElement | undefined;

describe('WorklistComponent', () => {
  it('shows a nurse only collection', () => {
    const { backend, el, fixture } = setUp(['lab.collect']);
    backend.expectOne('/api/v1/lab/collection').flush({ success: true, data: { waiting: [], collected: [] } });
    fixture.detectChanges();
    expect(tabs(el)).toEqual(['To collect']);
    backend.verify();
  });

  it('receives a scanned specimen and opens it for results', () => {
    const { backend, el, fixture, c } = setUp(['lab.collect', 'lab.process']);
    backend.expectOne('/api/v1/lab/collection').flush({ success: true, data: { waiting: [], collected: [] } });
    c.setStage('receive');
    backend.expectOne('/api/v1/lab/worklist?stage=receive').flush({ success: true, data: [] });
    fixture.detectChanges();
    c.barcode = ' BOLE27010400015 ';
    c.condition = 'HAEMOLYSED';
    c.scan();
    const receive = backend.expectOne('/api/v1/lab/specimens/receive');
    expect(receive.request.body).toEqual({ barcode: 'BOLE27010400015', condition: 'HAEMOLYSED', conditionNote: null });
    receive.flush({ success: true, data: order() });
    backend.expectOne('/api/v1/patients/summaries').flush({ success: true, data: [{ id: 'p1', restricted: false, fullName: 'Yonas Bekele' }] });
    backend.expectOne('/api/v1/lab/orders/l1/analyser-readings').flush({ success: true, data: { readings: [], unmappedCodes: [] } });
    backend.expectOne('/api/v1/lab/tests/t-hb').flush({ success: true, data: TEST });
    backend.expectOne('/api/v1/lab/worklist?stage=receive').flush({ success: true, data: [] });
    fixture.detectChanges();
    expect(c.barcode).toBe('');
    expect(c.condition).toBe('GOOD');
    expect(el.textContent).toContain('Identity checked by name and card, with the patient');
    expect(el.textContent).toContain('Enter results');
    expect(button(el, 'Save results')!.disabled).toBe(true);
    backend.verify();
  });

  it('keeps release closed on a critical value until the call is recorded', () => {
    const { backend, el, fixture, c } = setUp(['lab.process', 'lab.verify']);
    backend.expectOne('/api/v1/lab/worklist?stage=receive').flush({ success: true, data: [] });
    c.open('l1');
    backend.expectOne('/api/v1/lab/orders/l1').flush({ success: true, data: order({ status: 'RESULTED', pendingEntry: true,
      criticalPending: true, results: [{ id: 'r1', entryId: 'x1', analyteCode: 'HGB', analyteName: 'Haemoglobin', numericValue: 6.5,
        textValue: null, unit: 'g/dL', referenceLow: 13.5, referenceHigh: 17.5, rangeLabel: 'Male, 18 years and over',
        flag: 'PANIC_LOW', status: 'ENTERED', enteredByName: 'Dawit', enteredAt: '', verifiedByName: null, verifiedAt: null,
        criticalCalledAt: null, criticalCalledTo: null, amendmentReason: null,
        source: 'MANUAL', analyserName: null, analyserReadingId: null }] }) });
    backend.expectOne('/api/v1/lab/orders/l1/analyser-readings').flush({ success: true, data: { readings: [], unmappedCodes: [] } });
    backend.expectOne('/api/v1/patients/summaries').flush({ success: true, data: [] });
    backend.expectOne('/api/v1/lab/tests/t-hb').flush({ success: true, data: TEST });
    fixture.detectChanges();
    expect(el.textContent).toContain('Critically low');
    expect(button(el, 'Verify and release')!.disabled).toBe(true);
    expect(c.values['HGB']).toBe('6.5');

    c.calledTo = 'Dr Dawit, ward 3';
    c.readBack = true;
    c.call(c.selected()!);
    const call = backend.expectOne('/api/v1/lab/orders/l1/critical-call');
    expect(call.request.body).toEqual({ calledTo: 'Dr Dawit, ward 3', readBack: true });
    backend.verify();
  });

  const reading = (over = {}) => ({ id: 'rd1', analyteCode: 'HGB', analyserName: 'Haematology 1', sentValue: '10.24', sentUnit: 'g/dL',
    flags: 'L', receivedAt: '2027-01-04T06:30:00Z', analysedAt: null, numericValue: 10.2, textValue: null, problem: null, ...over });

  function opened(o: LabOrder, readings: unknown[]) {
    const s = setUp(['lab.process']);
    s.backend.expectOne('/api/v1/lab/worklist?stage=receive').flush({ success: true, data: [] });
    s.c.open('l1');
    s.backend.expectOne('/api/v1/lab/orders/l1').flush({ success: true, data: o });
    s.backend.expectOne('/api/v1/patients/summaries').flush({ success: true, data: [] });
    s.backend.expectOne('/api/v1/lab/orders/l1/analyser-readings').flush({ success: true, data: { readings, unmappedCodes: ['MCV'] } });
    s.backend.expectOne('/api/v1/lab/tests/t-hb').flush({ success: true, data: TEST });
    s.fixture.detectChanges();
    return s;
  }

  it("accepts the analyser's value by naming its reading, and a typed value as typed", () => {
    const { c, el, backend, fixture } = opened(order(), [reading()]);
    expect(c.values['HGB']).toBe('10.2');
    expect(el.textContent).toContain('From Haematology 1');
    expect(el.textContent).toContain('sent as 10.24');
    expect(el.textContent).toContain('not set up for this test: MCV');
    c.enter(c.selected()!, c.test()!);
    expect(backend.expectOne('/api/v1/lab/orders/l1/results').request.body.results)
      .toEqual([{ analyteCode: 'HGB', analyserReadingId: 'rd1' }]);

    c.type('HGB', '10.4');
    fixture.detectChanges();
    expect(button(el, 'Use it')).toBeTruthy();
    c.enter(c.selected()!, c.test()!);
    expect(backend.expectOne('/api/v1/lab/orders/l1/results').request.body.results)
      .toEqual([{ analyteCode: 'HGB', numericValue: '10.4' }]);
  });

  it('leaves the field empty and says why when a reading cannot be used', () => {
    const { c, el } = opened(order(), [reading({ numericValue: null, sentValue: '>25', problem: 'The analyser sent ">25", which is not a plain number.' })]);
    expect(c.values['HGB']).toBeUndefined();
    expect(el.textContent).toContain('>25');
    expect(button(el, 'Save results')!.disabled).toBe(true);
  });

  it('offers a newer reading beside a saved result without replacing it', () => {
    const saved = { id: 'r1', entryId: 'x1', analyteCode: 'HGB', analyteName: 'Haemoglobin', numericValue: 9.9, textValue: null,
      unit: 'g/dL', referenceLow: null, referenceHigh: null, rangeLabel: null, flag: null, status: 'ENTERED' as const,
      enteredByName: 'Dawit', enteredAt: '', verifiedByName: null, verifiedAt: null, criticalCalledAt: null, criticalCalledTo: null,
      amendmentReason: null, source: 'ANALYSER' as const, analyserName: 'Haematology 1', analyserReadingId: 'rd0' };
    const { c, el, fixture } = opened(order({ status: 'RESULTED', pendingEntry: true, results: [saved] }), [reading()]);
    expect(c.values['HGB']).toBe('9.9');
    expect(c.accepted['HGB']).toBeUndefined();
    button(el, 'Use it')!.click();
    fixture.detectChanges();
    expect(c.values['HGB']).toBe('10.2');
    expect(c.accepted['HGB']).toBe('rd1');
  });
});
