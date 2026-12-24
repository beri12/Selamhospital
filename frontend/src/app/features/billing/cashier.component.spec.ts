import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { AuthService } from '../../core/auth/auth.service';
import { FacilityDirectory } from '../../core/organization/facility-directory.service';
import { Invoice, Shift } from './billing.models';
import { CashierComponent } from './cashier.component';

function invoice(over: Partial<Invoice> = {}): Invoice {
  return { id: 'inv1', invoiceNumber: 'BOLE-INV-2027-000001', patientId: 'p1', encounterId: 'e1', status: 'ISSUED',
    currency: 'ETB', total: 412.5, paid: 0, outstanding: 412.5, unpricedLines: 0, createdAt: '2027-01-04T06:00:00Z',
    issuedAt: '2027-01-04T07:00:00Z', issuedByName: 'Tigist Alemu',
    lines: [
      { id: 'l1', serviceCode: 'CBC', description: 'Complete blood count', sourceType: 'CLINICAL_ORDER', sourceId: 'o1',
        quantity: 1, unitPrice: 150, lineTotal: 150, currency: 'ETB', status: 'PRICED', serviceDate: '2027-01-04',
        addedByName: 'Abebe Kebede', addedAt: '2027-01-04T06:00:00Z' },
      { id: 'l2', serviceCode: 'AMOX500', description: 'Amoxicillin 500 mg capsule', sourceType: 'DISPENSING', sourceId: 'd1',
        quantity: 21, unitPrice: 12.5, lineTotal: 262.5, currency: 'ETB', status: 'PRICED', serviceDate: '2027-01-04',
        addedByName: null, addedAt: '2027-01-04T06:30:00Z' }],
    payments: [], deferrals: [], ...over };
}

function shift(over: Partial<Shift> = {}): Shift {
  return { id: 's1', counterName: 'Counter 1', openedBy: 'u1', openedByName: 'Tigist Alemu', openedAt: '2027-01-04T05:00:00Z',
    openingFloat: 200, status: 'OPEN', totals: [], cashTaken: 0, expectedCash: 200, countedCash: null, variance: null,
    varianceNote: null, closedByName: null, closedAt: null, ...over };
}

const ROWS = [{ id: 'inv1', invoiceNumber: 'BOLE-INV-2027-000001', patientId: 'p1', encounterId: 'e1', status: 'ISSUED',
  currency: 'ETB', total: 412.5, paid: 0, outstanding: 412.5, lines: 2, unpricedLines: 0, createdAt: '2027-01-04T06:00:00Z',
  issuedAt: '2027-01-04T07:00:00Z' }];

function setUp(open: Shift | null, permissions = ['billing.collect', 'billing.invoice']) {
  TestBed.configureTestingModule({
    imports: [CashierComponent],
    providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([]),
      { provide: AuthService, useValue: { facilityId: signal('f1'), currentUser: signal({ userId: 'u1' }),
        hasPermission: (p: string) => permissions.includes(p) } },
      { provide: FacilityDirectory, useValue: { byId: signal(new Map([['f1', { id: 'f1', timeZone: 'Africa/Addis_Ababa' }]])) } }]
  });
  const fixture = TestBed.createComponent(CashierComponent);
  fixture.detectChanges();
  const backend = TestBed.inject(HttpTestingController);
  backend.expectOne('/api/v1/billing/invoices?status=UNPAID').flush({ success: true, data: ROWS });
  if (permissions.includes('billing.collect')) {
    backend.expectOne('/api/v1/billing/shifts/current').flush({ success: true, data: open });
  }
  backend.expectOne('/api/v1/billing/services').flush({ success: true, data: [] });
  backend.expectOne('/api/v1/patients/summaries').flush({ success: true, data: [
    { id: 'p1', fullName: 'Almaz Bekele', medicalRecordNumber: 'BOLE-000123', restricted: false }] });
  fixture.detectChanges();
  return { fixture, backend, el: fixture.nativeElement as HTMLElement, c: fixture.componentInstance };
}

const button = (el: HTMLElement, text: string) =>
  Array.from(el.querySelectorAll('button')).find((b) => b.textContent?.trim() === text) as HTMLButtonElement | undefined;

describe('CashierComponent', () => {
  it('lists invoices to pay by patient, and marks charges with no approved price', () => {
    const { fixture, backend, el, c } = setUp(shift());
    expect(el.textContent).toContain('Almaz Bekele');
    expect(el.textContent).toContain('BOLE-INV-2027-000001');
    expect(el.textContent).toContain('412.50');
    c.open('inv1');
    const lines = invoice().lines;
    backend.expectOne('/api/v1/billing/invoices/inv1').flush({ success: true, data: invoice({ status: 'OPEN', invoiceNumber: null,
      unpricedLines: 1, total: 150, outstanding: 150,
      lines: [lines[0], { ...lines[1], status: 'UNPRICED', unitPrice: null, lineTotal: null, currency: null }] }) });
    fixture.detectChanges();
    expect(el.textContent).toContain('No approved price');
    expect(el.textContent).toContain('cannot be issued');
    expect(button(el, 'Take payment')).toBeUndefined();
    backend.verify();
  });

  it('takes cash with change, shows the receipt, and resends the same key when the answer was lost', () => {
    const { fixture, backend, el, c } = setUp(shift());
    c.open('inv1');
    backend.expectOne('/api/v1/billing/invoices/inv1').flush({ success: true, data: invoice() });
    fixture.detectChanges();
    expect(c.amount).toBe(412.5);
    c.tendered = 500;
    fixture.detectChanges();
    expect(el.textContent).toContain('Change 87.50');

    button(el, 'Take payment')!.click();
    const first = backend.expectOne('/api/v1/billing/invoices/inv1/payments');
    const key = first.request.body.idempotencyKey;
    expect(first.request.body).toEqual({ method: 'CASH', amount: 412.5, tendered: 500, reference: null, idempotencyKey: key });
    first.error(new ProgressEvent('error'), { status: 0 });
    fixture.detectChanges();

    button(el, 'Take payment')!.click();
    const again = backend.expectOne('/api/v1/billing/invoices/inv1/payments');
    expect(again.request.body.idempotencyKey).toBe(key);
    again.flush({ success: true, data: { paymentId: 'pay1', receiptNumber: 'BOLE-RCT-2027-000001', facilityName: 'Selam Bole',
      facilityCode: 'BOLE', invoiceId: 'inv1', invoiceNumber: 'BOLE-INV-2027-000001', patientId: 'p1', method: 'CASH',
      amount: 412.5, currency: 'ETB', tendered: 500, changeGiven: 87.5, reference: null, takenByName: 'Tigist Alemu',
      counterName: 'Counter 1', paidAt: '2027-01-04T07:10:00Z', invoiceTotal: 412.5, paidToDate: 412.5, outstandingAfter: 0,
      lines: invoice().lines } });
    backend.expectOne('/api/v1/billing/shifts/current').flush({ success: true, data: shift({ cashTaken: 412.5, expectedCash: 612.5 }) });
    backend.expectOne('/api/v1/billing/invoices/inv1').flush({ success: true, data: invoice({ status: 'PAID', paid: 412.5, outstanding: 0 }) });
    backend.expectOne('/api/v1/billing/invoices?status=UNPAID').flush({ success: true, data: [] });
    fixture.detectChanges();
    expect(el.textContent).toContain('BOLE-RCT-2027-000001');
    expect(el.textContent).toContain('Print receipt');
    expect(el.textContent).toContain('The drawer should hold 612.50');
    // The next payment starts without the last patient's cash.
    expect(c.tendered).toBeNull();
    backend.verify();
  });

  it('asks why when the counted cash differs from what the drawer should hold', () => {
    const { fixture, backend, el, c } = setUp(shift({ cashTaken: 100, expectedCash: 300 }));
    c.counted = 290;
    fixture.detectChanges();
    expect(el.textContent).toContain('What explains the difference of -10.00');
    expect(button(el, 'Close shift')!.disabled).toBe(true);
    c.varianceNote = 'Change given twice';
    fixture.detectChanges();
    button(el, 'Close shift')!.click();
    const sent = backend.expectOne('/api/v1/billing/shifts/s1/close');
    expect(sent.request.body).toEqual({ countedCash: 290, note: 'Change given twice' });
    sent.flush({ success: true, data: shift({ status: 'CLOSED', countedCash: 290, variance: -10, varianceNote: 'Change given twice',
      closedAt: '2027-01-04T15:00:00Z' }) });
    fixture.detectChanges();
    expect(el.textContent).toContain('a difference of -10.00 (Change given twice)');
    expect(button(el, 'Open shift')).toBeDefined();
    backend.verify();
  });

  it('lets a supervisor release an invoice\'s medicines before payment, with a reason; not a cashier', () => {
    const medicines = () => invoice({ status: 'OPEN', invoiceNumber: null, lines: [{ ...invoice().lines[1],
      sourceType: 'PRESCRIPTION_ITEM', sourceId: 'item1' }] });
    const cashier = setUp(shift());
    cashier.c.open('inv1');
    cashier.backend.expectOne('/api/v1/billing/invoices/inv1').flush({ success: true, data: medicines() });
    cashier.fixture.detectChanges();
    expect(cashier.el.textContent).toContain('verified by the pharmacy');
    expect(button(cashier.el, 'Defer payment')).toBeUndefined();
    cashier.backend.verify();
    TestBed.resetTestingModule();

    const { fixture, backend, el, c } = setUp(null, ['billing.invoice', 'billing.approve']);
    c.open('inv1');
    backend.expectOne('/api/v1/billing/invoices/inv1').flush({ success: true, data: medicines() });
    fixture.detectChanges();
    expect(button(el, 'Defer payment')!.disabled).toBe(true);
    c.deferReason = 'Emergency admission, family paying tomorrow';
    fixture.detectChanges();
    button(el, 'Defer payment')!.click();
    const sent = backend.expectOne('/api/v1/billing/invoices/inv1/defer');
    expect(sent.request.body).toEqual({ reason: 'Emergency admission, family paying tomorrow' });
    sent.flush({ success: true, data: { ...medicines(), deferrals: [{ id: 'df1',
      reason: 'Emergency admission, family paying tomorrow', charges: 1, deferredByName: 'Yonas Haile',
      deferredAt: '2027-01-04T07:00:00Z' }] } });
    backend.match(() => true).forEach((r) => r.flush({ success: true, data: [] }));
    fixture.detectChanges();
    expect(el.textContent).toContain('Medicines released before payment by Yonas Haile');
    expect(c.deferReason).toBe('');
    backend.verify();
  });
});
