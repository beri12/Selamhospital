import { test } from '@playwright/test';
import { api, consult, eventually, login, ok, registerPatient, unique } from './support/api';
import { clearCounter, openShift, waitForLines } from './support/cashier';
import { expect, signIn } from './support/session';
import { STAFF, world } from './support/world';

/**
 * Brief workflow 13: completed clinical service → charge capture → invoice reconciliation.
 *
 * Neither charge is typed in by the cashier. The laboratory completes a blood count, which was charged when it
 * was ordered. The pharmacy verifies a prescription, which charges it; payment must come before the medicine is
 * given (workflow 3), so the medicine is dispensed after the invoice is paid. The invoice must hold exactly
 * those two charges at the approved prices, and the payment must reconcile with the shift.
 */
test('charges from the laboratory and the pharmacy reach the invoice and reconcile', async ({ browser }) => {
  const w = world();
  const patient = await registerPatient(await login(STAFF.reception.username), w.bole,
    { first: 'Abebech', father: 'Tilahun', grandfather: unique('Gebre'), dateOfBirth: '1984-06-30', sex: 'FEMALE' });
  const doctor = await login(STAFF.doctor.username);
  const encounter = await consult(await login(STAFF.reception.username), doctor, w.departmentId, patient.id);
  const order = async (body: object) => eventually('the order', async () => {
    const r = await api('POST', `/api/v1/encounters/${encounter.id}/orders`, doctor, body);
    return r.status === 200 || r.status === 201;
  });
  await order({ orderType: 'LABORATORY', itemCode: 'CBC', itemName: 'Complete blood count', priority: 'ROUTINE' });
  await order({ orderType: 'MEDICATION', itemCode: 'AMOX500', itemName: 'Amoxicillin 500 mg capsule', priority: 'ROUTINE',
    dose: '500 mg', route: 'ORAL', frequency: 'Three times a day', durationDays: 5, quantity: 15 });

  // The laboratory completes the test: collected, received, resulted, released.
  const nurse = await login(STAFF.nurse.username);
  const tech = await login(STAFF.labTech.username);
  const pathologist = await login(STAFF.pathologist.username);
  const labOrder = await eventually('the laboratory order', async () =>
    (await ok<any[]>('GET', '/api/v1/lab/orders?encounterId=' + encounter.id, doctor))[0]);
  const collected = await ok('POST', `/api/v1/lab/orders/${labOrder.id}/collect`, nurse);
  await ok('POST', '/api/v1/lab/specimens/receive', tech, { barcode: collected.samples[0].barcode });
  await ok('POST', `/api/v1/lab/orders/${labOrder.id}/results`, tech, { results: [{ analyteCode: 'HGB', numericValue: '13.1' }] });
  const released = await ok('POST', `/api/v1/lab/orders/${labOrder.id}/verify`, pathologist);
  expect(released.status).toBe('RELEASED');

  // The pharmacy verifies the prescription, which charges it.
  const pharmacist = await login(STAFF.pharmacist.username);
  const rx = await eventually('the prescription', async () => {
    const r = await api('GET', '/api/v1/pharmacy/prescriptions/by-encounter/' + encounter.id, pharmacist);
    return r.status === 200 ? r.json!.data : undefined;
  });
  await ok('POST', `/api/v1/pharmacy/prescriptions/${rx.id}/items/${rx.items[0].id}/verify`, pharmacist);

  // The cashier finds both charges on the patient's invoice, priced, and nothing else.
  await clearCounter(STAFF.cashier3.username);
  const cash = await signIn(browser, STAFF.cashier3.username);
  await openShift(cash, '0');
  const invoice = await waitForLines(cash, 'Not issued', patient.fullName, 2);
  await expect(invoice.locator('tbody')).toContainText('Complete blood count');
  await expect(invoice.locator('tbody')).toContainText('Amoxicillin 500 mg capsule');
  await expect(invoice.getByText('No approved price', { exact: true })).toHaveCount(0);
  // 150.00 for the blood count, 15 × 12.50 for the capsules.
  await expect(invoice.locator('tfoot')).toContainText('337.50');

  await invoice.getByRole('button', { name: 'Issue invoice' }).click();
  await expect(invoice.getByText(/BOLE-INV-\d{4}-\d{6}/)).toBeVisible();
  await invoice.getByLabel('Amount').fill('337.50');
  await invoice.getByLabel('Cash handed over').fill('337.50');
  await invoice.getByRole('button', { name: 'Take payment' }).click();
  await expect(cash.getByRole('region', { name: 'Receipt' })).toContainText(/BOLE-RCT-\d{4}-\d{6}/);
  await cash.getByRole('region', { name: 'Receipt' }).getByRole('button', { name: 'Close' }).click();

  // Paid, the medicine is given out.
  await eventually('the medicine to be released and given', async () => {
    const r = await api('POST', `/api/v1/pharmacy/prescriptions/${rx.id}/dispense`, pharmacist,
      { lines: [{ itemId: rx.items[0].id, quantity: 15 }], counselled: true });
    return r.status === 200;
  });

  // Reconciliation: the invoice is paid, the drawer holds exactly what was taken, and the shift closes level.
  await expect(invoice.getByText('Paid', { exact: true }).first()).toBeVisible();
  await cash.getByLabel('Cash counted').fill('337.50');
  await cash.getByRole('button', { name: 'Close shift' }).click();
  await expect(cash.getByRole('status')).toBeVisible();

  const billing = await login(STAFF.accountant.username);
  const invoices = await ok<any[]>('GET', '/api/v1/billing/invoices?patientId=' + patient.id + '&status=PAID', billing);
  const paid = invoices.find((i) => i.patientId === patient.id);
  expect(paid, 'the paid invoice').toBeTruthy();
  expect(Number(paid.total)).toBe(337.5);
  const shift = (await ok<any[]>('GET', '/api/v1/billing/shifts', billing))
    .find((s) => s.openedByName === STAFF.cashier3.name && s.status === 'CLOSED' && Number(s.cashTaken) === 337.5);
  expect(shift, 'the closed shift').toBeTruthy();
  expect(Number(shift.variance)).toBe(0);
});
