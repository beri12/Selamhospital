import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { AuthService } from '../../core/auth/auth.service';
import { FacilityDirectory } from '../../core/organization/facility-directory.service';
import { DispensingComponent } from './dispensing.component';
import { Prescription, PrescriptionItem } from './pharmacy.models';

function item(over: Partial<PrescriptionItem> = {}): PrescriptionItem {
  return { id: 'i1', clinicalOrderId: 'c1', medicineId: 'm1', medicineCode: 'AMOX500', medicineName: 'Amoxicillin 500 mg capsule',
    dose: '1 capsule', route: 'ORAL', frequency: 'Three times a day', durationDays: 7, quantity: 21, dispensedQuantity: 0,
    unitOfIssue: 'CAPSULE', controlled: false, priority: 'ROUTINE', instructions: null, safetyOverrideReason: null,
    status: 'VERIFIED', verifiedBy: 'u-hirut', verifiedByName: 'Hirut Tesfaye', verifiedAt: '2027-01-04T06:30:00Z',
    rejectedReason: null, onHand: 15, plan: [{ stockId: 's1', batchId: 'b1', batchNumber: 'AM-0301', expiry: '2027-03-01', quantity: 15 }],
    payment: { basis: 'PAID', invoiceNumber: 'BOLE-INV-2027-000001', clearedByName: 'Tigist Alemu',
      clearedAt: '2027-01-04T06:45:00Z', note: null },
    ...over };
}

function rx(items: PrescriptionItem[]): Prescription {
  return { id: 'rx1', encounterId: 'e1', patientId: 'p1', prescriberId: 'd1', prescriberName: 'Dr Dawit Haile',
    status: 'IN_PREPARATION', prescribedAt: '2027-01-04T06:00:00Z', items, dispensings: [] };
}

const QUEUE = [{ id: 'rx1', encounterId: 'e1', patientId: 'p1', prescriberName: 'Dr Dawit Haile', status: 'IN_PREPARATION',
  prescribedAt: '2027-01-04T06:00:00Z', priority: 'URGENT', items: 1, toVerify: 0, toDispense: 1, controlled: false }];

function setUp(me: string) {
  TestBed.configureTestingModule({
    imports: [DispensingComponent],
    providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([]),
      { provide: AuthService, useValue: { facilityId: signal('f1'), currentUser: signal({ userId: me }),
        hasPermission: (p: string) => ['pharmacy.dispense', 'stock.manage'].includes(p) } },
      { provide: FacilityDirectory, useValue: { byId: signal(new Map([['f1', { id: 'f1', timeZone: 'Africa/Addis_Ababa' }]])) } }]
  });
  const fixture = TestBed.createComponent(DispensingComponent);
  fixture.detectChanges();
  const backend = TestBed.inject(HttpTestingController);
  backend.expectOne('/api/v1/pharmacy/prescriptions?open=true').flush({ success: true, data: QUEUE });
  backend.expectOne('/api/v1/patients/summaries').flush({ success: true, data: [
    { id: 'p1', fullName: 'Almaz Bekele', medicalRecordNumber: 'BOLE-000123', restricted: false }] });
  fixture.detectChanges();
  return { fixture, backend, el: fixture.nativeElement as HTMLElement, c: fixture.componentInstance };
}

const button = (el: HTMLElement, text: string) =>
  Array.from(el.querySelectorAll('button')).find((b) => b.textContent?.trim() === text) as HTMLButtonElement | undefined;

describe('DispensingComponent', () => {
  it('lists waiting prescriptions with the patient, and opens one with the batches it will take', () => {
    const { fixture, backend, el, c } = setUp('u-meron');
    expect(el.textContent).toContain('Almaz Bekele');
    expect(el.textContent).toContain('1 to dispense');
    c.open('rx1');
    backend.expectOne('/api/v1/pharmacy/prescriptions/rx1').flush({ success: true, data: rx([item()]) });
    fixture.detectChanges();
    expect(el.textContent).toContain('15 in usable stock');
    expect(el.textContent).toContain('AM-0301');
    // Offered what is in stock, not the whole prescription.
    expect(c.quantities['i1']).toBe(15);
    backend.verify();
  });

  it('dispenses the ticked items with their quantities and whether the patient was counselled', () => {
    const { fixture, backend, el, c } = setUp('u-meron');
    c.open('rx1');
    backend.expectOne('/api/v1/pharmacy/prescriptions/rx1').flush({ success: true, data: rx([item()]) });
    fixture.detectChanges();
    c.counselled = true;
    button(el, 'Dispense')!.click();
    const sent = backend.expectOne('/api/v1/pharmacy/prescriptions/rx1/dispense');
    expect(sent.request.body).toEqual({ lines: [{ itemId: 'i1', quantity: 15 }], counselled: true });
    sent.flush({ success: true, data: rx([item({ status: 'PARTIALLY_DISPENSED', dispensedQuantity: 15, onHand: 0, plan: [] })]) });
    backend.expectOne('/api/v1/pharmacy/prescriptions?open=true').flush({ success: true, data: QUEUE });
    fixture.detectChanges();
    expect(el.textContent).toContain('15 given');
    expect(c.counselled).toBeFalse();
    backend.verify();
  });

  it('tells the pharmacist who verified a controlled medicine that another pharmacist dispenses it', () => {
    const { fixture, backend, el, c } = setUp('u-hirut');
    c.open('rx1');
    backend.expectOne('/api/v1/pharmacy/prescriptions/rx1').flush({ success: true, data: rx([item({ controlled: true, medicineName: 'Morphine sulfate 10 mg tablet' })]) });
    fixture.detectChanges();
    expect(el.textContent).toContain('another pharmacist dispenses it');
    expect(button(el, 'Dispense')).toBeUndefined();
    backend.verify();
  });

  it('holds back a verified medicine until it is paid for, and checks again on request', () => {
    const { fixture, backend, el, c } = setUp('u-meron');
    c.open('rx1');
    backend.expectOne('/api/v1/pharmacy/prescriptions/rx1').flush({ success: true, data: rx([item({ payment: null })]) });
    fixture.detectChanges();
    expect(el.textContent).toContain('Waiting for payment');
    expect(button(el, 'Dispense')).toBeUndefined();
    button(el, 'Check again')!.click();
    backend.expectOne('/api/v1/pharmacy/prescriptions/rx1').flush({ success: true, data: rx([item()]) });
    backend.expectOne('/api/v1/pharmacy/prescriptions?open=true').flush({ success: true, data: QUEUE });
    fixture.detectChanges();
    expect(el.textContent).toContain('Paid on BOLE-INV-2027-000001');
    expect(button(el, 'Dispense')).toBeDefined();
    backend.verify();
  });
});
