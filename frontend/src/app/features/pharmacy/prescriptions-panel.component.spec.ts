import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { AuthService } from '../../core/auth/auth.service';
import { Prescription, PrescriptionItem } from './pharmacy.models';
import { PrescriptionsPanelComponent } from './prescriptions-panel.component';

const AMOX = { id: 'm1', code: 'AMOX500', genericName: 'Amoxicillin', brandName: null, strength: '500 mg', dosageForm: 'CAPSULE',
  unitOfIssue: 'CAPSULE', drugClass: 'PENICILLIN', controlled: false, active: true, version: 0 };

function item(over: Partial<PrescriptionItem> = {}): PrescriptionItem {
  return { id: 'i1', clinicalOrderId: 'c1', medicineId: 'm1', medicineCode: 'AMOX500', medicineName: 'Amoxicillin 500 mg capsule',
    dose: '1 capsule', route: 'ORAL', frequency: 'Three times a day', durationDays: 7, quantity: 21, dispensedQuantity: 0,
    unitOfIssue: 'CAPSULE', controlled: false, priority: 'ROUTINE', instructions: null, safetyOverrideReason: null,
    status: 'PENDING', verifiedBy: null, verifiedByName: null, verifiedAt: null, rejectedReason: null, onHand: null, plan: null, payment: null,
    ...over };
}

function rx(items: PrescriptionItem[], over: Partial<Prescription> = {}): Prescription {
  return { id: 'rx1', encounterId: 'e1', patientId: 'p1', prescriberId: 'd1', prescriberName: 'Dr Dawit Haile', status: 'NEW',
    prescribedAt: '2027-01-04T06:00:00Z', items, dispensings: [], ...over };
}

function setUp(permissions: string[], open = true) {
  TestBed.configureTestingModule({
    imports: [PrescriptionsPanelComponent],
    providers: [provideHttpClient(), provideHttpClientTesting(),
      { provide: AuthService, useValue: { facilityId: signal('f1'), hasPermission: (p: string) => permissions.includes(p) } }]
  });
  const fixture = TestBed.createComponent(PrescriptionsPanelComponent);
  fixture.componentRef.setInput('encounterId', 'e1');
  fixture.componentRef.setInput('open', open);
  fixture.detectChanges();
  return { fixture, backend: TestBed.inject(HttpTestingController), el: fixture.nativeElement as HTMLElement, c: fixture.componentInstance };
}

const DOCTOR = ['order.place', 'prescription.write', 'encounter.document'];

describe('PrescriptionsPanelComponent', () => {
  it('prescribes from the formulary with dose, frequency and quantity, through the clinical service', () => {
    const { fixture, backend, el, c } = setUp(DOCTOR);
    backend.expectOne('/api/v1/pharmacy/prescriptions/by-encounter/e1').flush({ success: true, data: null });
    backend.expectOne('/api/v1/encounters/e1/orders').flush({ success: true, data: [] });
    backend.expectOne('/api/v1/pharmacy/medicines?activeOnly=true').flush({ success: true, data: [AMOX] });
    fixture.detectChanges();
    expect(el.textContent).toContain('Nothing prescribed.');

    c.medicineId = 'm1';
    c.dose = '1 capsule';
    c.frequency = 'Three times a day';
    c.durationDays = 7;
    c.quantity = 21;
    c.prescribe();
    const placed = backend.expectOne((r) => r.method === 'POST' && r.url === '/api/v1/encounters/e1/orders');
    expect(placed.request.body).toEqual(jasmine.objectContaining({ orderType: 'MEDICATION', itemCode: 'AMOX500', dose: '1 capsule',
      route: 'ORAL', frequency: 'Three times a day', durationDays: 7, quantity: 21, safetyOverrideReason: null }));
    placed.flush({ success: true, data: { id: 'c1', warning: null } });

    backend.expectOne('/api/v1/pharmacy/prescriptions/by-encounter/e1').flush({ success: true, data: rx([item()]) });
    backend.expectOne('/api/v1/encounters/e1/orders').flush({ success: true, data: [{ id: 'c1', orderType: 'MEDICATION', itemName: 'Amoxicillin' }] });
    fixture.detectChanges();
    expect(el.textContent).toContain('Amoxicillin 500 mg capsule');
    expect(el.textContent).toContain('Waiting for the pharmacist');
    expect(el.textContent).toContain('21 capsules');
    backend.verify();
  });

  it('asks for a written reason when the allergy check blocks, and sends it with the second try', () => {
    const { fixture, backend, el, c } = setUp(DOCTOR);
    backend.expectOne('/api/v1/pharmacy/prescriptions/by-encounter/e1').flush({ success: true, data: null });
    backend.expectOne('/api/v1/encounters/e1/orders').flush({ success: true, data: [] });
    backend.expectOne('/api/v1/pharmacy/medicines?activeOnly=true').flush({ success: true, data: [AMOX] });
    Object.assign(c, { medicineId: 'm1', dose: '1 capsule', frequency: 'Three times a day', quantity: 21 });
    c.prescribe();
    backend.expectOne((r) => r.method === 'POST').flush(
      { success: false, error: { code: 'PRESCRIBING_BLOCKED', message: 'This patient has a recorded anaphylaxis to Penicillin.' } },
      { status: 409, statusText: 'Conflict' });
    fixture.detectChanges();
    expect(el.textContent).toContain('recorded anaphylaxis');
    const submit = Array.from(el.querySelectorAll('button')).find((b) => b.textContent?.includes('Prescribe with this reason'))!;
    expect(submit.disabled).toBeTrue();

    c.override = 'Tolerated amoxicillin in 2025';
    c.prescribe();
    const second = backend.expectOne((r) => r.method === 'POST');
    expect(second.request.body.safetyOverrideReason).toBe('Tolerated amoxicillin in 2025');
    second.flush({ success: true, data: { id: 'c2', warning: 'Amoxicillin belongs to the penicillin class.' } });
    backend.expectOne('/api/v1/pharmacy/prescriptions/by-encounter/e1').flush({ success: true, data: null });
    backend.expectOne('/api/v1/encounters/e1/orders').flush({ success: true, data: [] });
    fixture.detectChanges();
    expect(el.textContent).toContain('penicillin class');
    backend.verify();
  });

  it('shows a nurse what was given, without the prescribing form', () => {
    const { fixture, backend, el } = setUp(['encounter.document']);
    backend.expectOne('/api/v1/pharmacy/prescriptions/by-encounter/e1').flush({ success: true, data: rx(
      [item({ status: 'DISPENSED', dispensedQuantity: 21 }), item({ id: 'i2', clinicalOrderId: 'c2', medicineName: 'Old tonic',
        status: 'REJECTED', rejectedReason: 'Not in the formulary' })],
      { dispensings: [{ id: 'd1', dispensedByName: 'Hirut Tesfaye', checkedByName: null, counselled: true,
        dispensedAt: '2027-01-04T07:00:00Z', lines: [] }] }) });
    backend.expectOne('/api/v1/encounters/e1/orders').flush({ success: true, data: [] });
    backend.expectNone('/api/v1/pharmacy/medicines?activeOnly=true');
    fixture.detectChanges();
    expect(el.querySelector('form')).toBeNull();
    expect(el.textContent).toContain('21 given');
    expect(el.textContent).toContain('Not in the formulary');
    expect(el.textContent).toContain('by Hirut Tesfaye');
    backend.verify();
  });
});
