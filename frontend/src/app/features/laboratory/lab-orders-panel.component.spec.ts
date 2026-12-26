import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { AuthService } from '../../core/auth/auth.service';
import { LabOrdersPanelComponent } from './lab-orders-panel.component';
import { LabOrder } from './laboratory.models';

const TEST = { id: 't-hb', code: 'HB', name: 'Haemoglobin', specimenType: 'EDTA whole blood', department: 'Haematology',
  turnaroundMinutes: 60, active: true, version: 0, analytes: [] };

function released(over: Partial<LabOrder> = {}): LabOrder {
  return {
    id: 'l1', clinicalOrderId: 'c1', encounterId: 'e1', patientId: 'p1', testId: 't-hb', testCode: 'HB',
    testName: 'Haemoglobin', specimenType: 'EDTA whole blood', priority: 'ROUTINE', status: 'RELEASED',
    refusedReason: null, orderedAt: '2027-01-04T06:00:00Z', orderingClinicianName: 'Dr Dawit Haile',
    releasedAt: '2027-01-04T07:00:00Z', amended: false, awaitingReview: true, reviewedByName: null, reviewedAt: null,
    pendingEntry: false, criticalPending: false, samples: [],
    results: [{ id: 'r1', entryId: 'x1', analyteCode: 'HGB', analyteName: 'Haemoglobin', numericValue: 6.5, textValue: null,
      unit: 'g/dL', referenceLow: 13.5, referenceHigh: 17.5, rangeLabel: 'Male, 18 years and over', flag: 'PANIC_LOW',
      status: 'VERIFIED', enteredByName: 'Lemlem', enteredAt: '2027-01-04T06:50:00Z', verifiedByName: 'Yonas',
      verifiedAt: '2027-01-04T07:00:00Z', criticalCalledAt: '2027-01-04T06:55:00Z', criticalCalledTo: 'Dr Dawit',
      amendmentReason: null,
      source: 'MANUAL', analyserName: null, analyserReadingId: null }],
    ...over
  };
}

function setUp(permissions: string[], open = true) {
  TestBed.configureTestingModule({
    imports: [LabOrdersPanelComponent],
    providers: [provideHttpClient(), provideHttpClientTesting(),
      { provide: AuthService, useValue: { facilityId: signal('f1'), hasPermission: (p: string) => permissions.includes(p) } }]
  });
  const fixture = TestBed.createComponent(LabOrdersPanelComponent);
  fixture.componentRef.setInput('encounterId', 'e1');
  fixture.componentRef.setInput('open', open);
  fixture.detectChanges();
  return { fixture, backend: TestBed.inject(HttpTestingController), el: fixture.nativeElement as HTMLElement };
}

const button = (el: HTMLElement, text: string) =>
  Array.from(el.querySelectorAll('button')).find((b) => b.textContent?.trim() === text);

describe('LabOrdersPanelComponent', () => {
  it('orders a test from the laboratory list through the clinical service, and shows it as sent until it arrives', () => {
    vi.useFakeTimers();
    const { fixture, backend, el } = setUp(['order.place', 'encounter.document']);
    backend.expectOne('/api/v1/lab/orders?encounterId=e1').flush({ success: true, data: [] });
    backend.expectOne('/api/v1/encounters/e1/orders').flush({ success: true, data: [] });
    backend.expectOne('/api/v1/lab/tests?activeOnly=true').flush({ success: true, data: [TEST] });
    fixture.detectChanges();

    fixture.componentInstance.testId = 't-hb';
    fixture.componentInstance.priority = 'STAT';
    fixture.componentInstance.place();
    const placed = backend.expectOne('/api/v1/encounters/e1/orders');
    expect(placed.request.method).toBe('POST');
    expect(placed.request.body).toEqual(expect.objectContaining({ orderType: 'LABORATORY', itemCode: 'HB', itemName: 'Haemoglobin', priority: 'STAT' }));
    placed.flush({ success: true, data: { id: 'c1' } });

    backend.expectOne('/api/v1/lab/orders?encounterId=e1').flush({ success: true, data: [] });
    backend.expectOne('/api/v1/encounters/e1/orders').flush({ success: true, data: [
      { id: 'c1', orderType: 'LABORATORY', itemCode: 'HB', itemName: 'Haemoglobin', priority: 'STAT', status: 'PLACED', orderedAt: '' }] });
    fixture.detectChanges();
    expect(el.textContent).toContain('sending to the laboratory');

    vi.advanceTimersByTime(2000);
    backend.expectOne('/api/v1/lab/orders?encounterId=e1').flush({ success: true, data: [
      released({ status: 'AWAITING_COLLECTION', releasedAt: null, results: [], awaitingReview: false })] });
    backend.expectOne('/api/v1/encounters/e1/orders').flush({ success: true, data: [
      { id: 'c1', orderType: 'LABORATORY', itemCode: 'HB', itemName: 'Haemoglobin', priority: 'STAT', status: 'PLACED', orderedAt: '' }] });
    fixture.detectChanges();
    expect(el.textContent).not.toContain('sending to the laboratory');
    expect(el.textContent).toContain('To collect');
    vi.advanceTimersByTime(5000);
    backend.verify();
  });

  it('shows released results with their flag in words, and records the doctor has seen them', () => {
    const { fixture, backend, el } = setUp(['order.place', 'encounter.document']);
    backend.expectOne('/api/v1/lab/orders?encounterId=e1').flush({ success: true, data: [released()] });
    backend.expectOne('/api/v1/encounters/e1/orders').flush({ success: true, data: [] });
    backend.expectOne('/api/v1/lab/tests?activeOnly=true').flush({ success: true, data: [TEST] });
    fixture.detectChanges();
    expect(el.textContent).toContain('Critically low');
    expect(el.textContent).toContain('13.5 to 17.5 g/dL');

    button(el, 'I have seen these results')!.click();
    const review = backend.expectOne('/api/v1/lab/orders/l1/review');
    expect(review.request.method).toBe('POST');
    review.flush({ success: true, data: released({ awaitingReview: false, reviewedByName: 'Dr Dawit Haile', reviewedAt: '2027-01-04T07:05:00Z' }) });
    fixture.detectChanges();
    expect(button(el, 'I have seen these results')).toBeUndefined();
    expect(el.textContent).toContain('Seen by Dr Dawit Haile');
    backend.verify();
  });

  it('lets a nurse read but not order or review', () => {
    const { fixture, backend, el } = setUp(['encounter.document']);
    backend.expectOne('/api/v1/lab/orders?encounterId=e1').flush({ success: true, data: [released()] });
    backend.expectOne('/api/v1/encounters/e1/orders').flush({ success: true, data: [] });
    backend.expectNone('/api/v1/lab/tests?activeOnly=true');
    fixture.detectChanges();
    expect(button(el, 'Order test')).toBeUndefined();
    expect(button(el, 'I have seen these results')).toBeUndefined();
    expect(el.textContent).toContain('Not yet reviewed by a doctor');
    backend.verify();
  });
});
