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
    samples: [{ id: 's1', barcode: 'BOLE27010400015', specimenType: 'EDTA whole blood', status: 'RECEIVED',
      collectedAt: '2027-01-04T06:10:00Z', collectedByName: 'Tigist', receivedAt: '2027-01-04T06:20:00Z',
      receivedByName: 'Dawit', rejectionReason: null, rejectedAt: null }],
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
    backend.expectOne('/api/v1/lab/worklist?stage=collect').flush({ success: true, data: [] });
    fixture.detectChanges();
    expect(tabs(el)).toEqual(['To collect']);
    backend.verify();
  });

  it('receives a scanned specimen and opens it for results', () => {
    const { backend, el, fixture, c } = setUp(['lab.collect', 'lab.process']);
    backend.expectOne('/api/v1/lab/worklist?stage=collect').flush({ success: true, data: [] });
    c.setStage('receive');
    backend.expectOne('/api/v1/lab/worklist?stage=receive').flush({ success: true, data: [] });
    fixture.detectChanges();
    c.barcode = ' BOLE27010400015 ';
    c.scan();
    const receive = backend.expectOne('/api/v1/lab/specimens/receive');
    expect(receive.request.body).toEqual({ barcode: 'BOLE27010400015' });
    receive.flush({ success: true, data: order() });
    backend.expectOne('/api/v1/patients/summaries').flush({ success: true, data: [{ id: 'p1', restricted: false, fullName: 'Yonas Bekele' }] });
    backend.expectOne('/api/v1/lab/tests/t-hb').flush({ success: true, data: TEST });
    backend.expectOne('/api/v1/lab/worklist?stage=receive').flush({ success: true, data: [] });
    fixture.detectChanges();
    expect(c.barcode).toBe('');
    expect(el.textContent).toContain('Enter results');
    expect(button(el, 'Save results')!.disabled).toBeTrue();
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
        criticalCalledAt: null, criticalCalledTo: null, amendmentReason: null }] }) });
    backend.expectOne('/api/v1/patients/summaries').flush({ success: true, data: [] });
    backend.expectOne('/api/v1/lab/tests/t-hb').flush({ success: true, data: TEST });
    fixture.detectChanges();
    expect(el.textContent).toContain('Critically low');
    expect(button(el, 'Verify and release')!.disabled).toBeTrue();
    expect(c.values['HGB']).toBe('6.5');

    c.calledTo = 'Dr Dawit, ward 3';
    c.readBack = true;
    c.call(c.selected()!);
    const call = backend.expectOne('/api/v1/lab/orders/l1/critical-call');
    expect(call.request.body).toEqual({ calledTo: 'Dr Dawit, ward 3', readBack: true });
    backend.verify();
  });
});
