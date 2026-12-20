import { Browser, Page, test } from '@playwright/test';
import { api, consult, eventually, login, ok, registerPatient, unique } from './support/api';
import { clearCounter, openShift, waitForLines } from './support/cashier';
import { expect, go, signIn } from './support/session';
import { STAFF, world } from './support/world';

async function amoxicillinOnShelf(store: Page): Promise<number> {
  await store.reload();
  const row = store.locator('tbody tr', { hasText: 'AM-2811' });
  await expect(row).toBeVisible();
  return parseInt((await row.locator('td').nth(3).innerText()).replace(/[^\d]/g, ''), 10);
}

/** The doctor prescribes 21 capsules from the consultation; returns the doctor's page. */
async function prescribe(browser: Browser, encounterId: string): Promise<Page> {
  const doctor = await signIn(browser, STAFF.doctor.username);
  await go(doctor, '/consultation/' + encounterId);
  const panel = doctor.getByRole('region', { name: 'Prescriptions' });
  await expect(panel).toBeVisible();
  await doctor.locator('select[name=rxMedicine]').selectOption({ label: 'Amoxicillin 500 mg capsule' });
  await doctor.locator('input[name=rxDose]').fill('1 capsule');
  await doctor.locator('input[name=rxFrequency]').fill('Three times a day');
  await doctor.locator('input[name=rxDays]').fill('7');
  await doctor.locator('input[name=rxQuantity]').fill('21');
  await panel.getByRole('button', { name: 'Prescribe' }).click();
  await expect(panel.getByText('Waiting for the pharmacist')).toBeVisible({ timeout: 30_000 });
  return doctor;
}

/** The pharmacist opens the patient's prescription and verifies it; returns the prescription region. */
async function verify(pharmacist: Page, patientName: string) {
  await expect(async () => {
    await go(pharmacist, '/home');
    await go(pharmacist, '/pharmacy');
    await expect(pharmacist.getByRole('button', { name: patientName })).toBeVisible({ timeout: 2_000 });
  }).toPass({ timeout: 30_000 });
  await pharmacist.getByRole('button', { name: patientName }).click();
  const rx = pharmacist.getByRole('region', { name: 'Prescription' });
  await rx.getByRole('button', { name: 'Verify' }).click();
  await expect(rx.getByText(`Verified by ${STAFF.pharmacist.name}`)).toBeVisible();
  return rx;
}

/** Brief workflow 3: doctor creates prescription → pharmacy verifies → payment → dispensing → inventory deduction. */
test('prescribe, verify, pay, then dispense from stock', async ({ browser }) => {
  const w = world();
  const patient = await registerPatient(await login(STAFF.reception.username), w.bole,
    { first: 'Yonas', father: 'Bekele', grandfather: unique('Worku'), dateOfBirth: '1979-07-02', sex: 'MALE' });
  const encounter = await consult(await login(STAFF.reception.username), await login(STAFF.doctor.username), w.departmentId, patient.id);

  const store = await signIn(browser, STAFF.store.username);
  const before = await amoxicillinOnShelf(store);
  const doctor = await prescribe(browser, encounter.id);

  // Verified: charged, but not given out until it is paid for.
  const pharmacist = await signIn(browser, STAFF.pharmacist.username);
  const rx = await verify(pharmacist, patient.fullName);
  await expect(rx.getByText('Waiting for payment')).toBeVisible();
  await expect(rx.getByRole('button', { name: 'Dispense' })).toHaveCount(0);
  // The service refuses it too, whatever the screen shows.
  const prescription = await ok('GET', '/api/v1/pharmacy/prescriptions/by-encounter/' + encounter.id,
    await login(STAFF.pharmacist.username));
  const refused = await api('POST', `/api/v1/pharmacy/prescriptions/${prescription.id}/dispense`,
    await login(STAFF.pharmacist.username), { lines: [{ itemId: prescription.items[0].id, quantity: 21 }], counselled: true });
  expect(refused.json?.error?.code).toBe('PAYMENT_REQUIRED');
  expect(await amoxicillinOnShelf(store)).toBe(before);

  // The patient pays at the cashier: 21 capsules at 12.50.
  await clearCounter(STAFF.cashier2.username);
  const cash = await signIn(browser, STAFF.cashier2.username);
  await openShift(cash, '100');
  const invoice = await waitForLines(cash, 'Not issued', patient.fullName, 1);
  await expect(invoice.locator('tbody tr').first()).toContainText('Amoxicillin 500 mg capsule');
  await expect(invoice.locator('tbody tr').first()).toContainText('verified by the pharmacy');
  await expect(invoice.locator('tfoot')).toContainText('262.50');
  await invoice.getByRole('button', { name: 'Issue invoice' }).click();
  await expect(invoice.getByText(/BOLE-INV-\d{4}-\d{6}/)).toBeVisible();
  const invoiceNumber = (await invoice.getByText(/BOLE-INV-\d{4}-\d{6}/).first().innerText()).match(/BOLE-INV-\d{4}-\d{6}/)![0];
  await invoice.getByLabel('Amount').fill('262.50');
  await invoice.getByLabel('Cash handed over').fill('300');
  await expect(invoice.getByText(/^Change /)).toContainText('37.50');
  await invoice.getByRole('button', { name: 'Take payment' }).click();
  const receipt = cash.getByRole('region', { name: 'Receipt' });
  await expect(receipt).toContainText(/BOLE-RCT-\d{4}-\d{6}/);
  await expect(receipt).toContainText('262.50');

  // Billing tells the pharmacy; the pharmacist checks again and gives it from the batch expiring first.
  await expect(async () => {
    await rx.getByRole('button', { name: 'Check again' }).click();
    await expect(rx.getByText(`Paid on ${invoiceNumber}`)).toBeVisible({ timeout: 2_000 });
  }).toPass({ timeout: 30_000 });
  const line = rx.getByRole('listitem', { name: 'Amoxicillin 500 mg capsule' });
  await expect(line.getByText('in usable stock')).toContainText('AM-2811');
  await line.locator('input[type=number]').fill('21');
  await rx.locator('input[name=counselled]').check();
  await rx.getByRole('button', { name: 'Dispense' }).click();
  await expect(rx.getByText('Given', { exact: true })).toBeVisible();

  // Inventory: the shelf holds 21 fewer. The doctor sees it dispensed.
  expect(await amoxicillinOnShelf(store)).toBe(before - 21);
  await go(doctor, '/queue');
  await go(doctor, '/consultation/' + encounter.id);
  await expect(doctor.getByRole('region', { name: 'Prescriptions' }).getByText('Dispensed').first()).toBeVisible();

  await cash.getByLabel('Cash counted').fill('362.50');
  await cash.getByRole('button', { name: 'Close shift' }).click();
  await expect(cash.getByRole('status')).toBeVisible();
});

/** The release valve: an emergency patient gets the medicine first, on a billing supervisor's recorded decision. */
test('a billing supervisor defers payment, with a reason, and the medicine is given; the debt stays', async ({ browser }) => {
  const w = world();
  const patient = await registerPatient(await login(STAFF.reception.username), w.bole,
    { first: 'Kebede', father: 'Lemma', grandfather: unique('Ayele'), dateOfBirth: '1950-02-11', sex: 'MALE' });
  const encounter = await consult(await login(STAFF.reception.username), await login(STAFF.doctor.username), w.departmentId, patient.id);
  await prescribe(browser, encounter.id);
  const pharmacist = await signIn(browser, STAFF.pharmacist.username);
  const rx = await verify(pharmacist, patient.fullName);
  await expect(rx.getByText('Waiting for payment')).toBeVisible();

  // A cashier cannot defer; the accountant can, and must say why.
  const cashier = await login(STAFF.cashier.username);
  const open = await eventually('the charge to reach billing', async () => {
    const found = await ok<any[]>('GET', `/api/v1/billing/invoices?status=OPEN&patientId=${patient.id}`, cashier);
    return found.length === 1 ? found : undefined;
  });
  expect((await api('POST', `/api/v1/billing/invoices/${open[0].id}/defer`, cashier,
    { reason: 'Trying to skip the queue' })).status).toBe(403);

  const accountant = await signIn(browser, STAFF.accountant.username);
  await go(accountant, '/billing');
  const invoice = await waitForLines(accountant, 'Not issued', patient.fullName, 1);
  const form = invoice.getByRole('form', { name: 'Defer payment' });
  await expect(form.getByRole('button', { name: 'Defer payment' })).toBeDisabled();
  await form.getByLabel(/Why must the medicines be given before payment/).fill('Admitted through emergency; family paying on arrival');
  await form.getByRole('button', { name: 'Defer payment' }).click();
  await expect(invoice.getByText(`Medicines released before payment by ${STAFF.accountant.name}`)).toBeVisible();
  await expect(invoice.locator('tfoot')).toContainText('262.50');

  await expect(async () => {
    await rx.getByRole('button', { name: 'Check again' }).click();
    await expect(rx.getByText(`Payment deferred by ${STAFF.accountant.name}`)).toBeVisible({ timeout: 2_000 });
  }).toPass({ timeout: 30_000 });
  await rx.getByRole('listitem', { name: 'Amoxicillin 500 mg capsule' }).locator('input[type=number]').fill('21');
  await rx.locator('input[name=counselled]').check();
  await rx.getByRole('button', { name: 'Dispense' }).click();
  await expect(rx.getByText('Given', { exact: true })).toBeVisible();

  // What is owed does not change: the invoice is still there to be paid.
  const still = await ok<any[]>('GET', `/api/v1/billing/invoices?patientId=${patient.id}`, cashier);
  expect(still.find((i) => i.id === open[0].id)?.outstanding).toBeGreaterThan(0);
});
