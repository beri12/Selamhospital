import { Page, test } from '@playwright/test';
import { login, ok, registerPatient, unique } from './support/api';
import { clearCounter, openShift, waitForLines } from './support/cashier';
import { expect, go, signIn } from './support/session';
import { STAFF, world } from './support/world';

async function amoxicillinOnShelf(store: Page): Promise<number> {
  await store.reload();
  const row = store.locator('tbody tr', { hasText: 'AM-2811' });
  await expect(row).toBeVisible();
  return parseInt((await row.locator('td').nth(3).innerText()).replace(/[^\d]/g, ''), 10);
}

/**
 * Brief workflow 3: doctor creates prescription → pharmacy verifies → payment → dispensing → inventory deduction.
 *
 * Built differently from the brief in one respect: nothing makes dispensing wait for payment. The charge is
 * raised when the medicine is given, and the cashier takes payment afterwards. This test follows the order
 * the system has; it does not claim the payment gate exists.
 */
test('prescribe, verify, dispense from stock, then pay', async ({ browser }) => {
  test.info().annotations.push({ type: 'gap', description: 'Payment before dispensing is not built: charged at dispensing, paid after.' });
  const w = world();
  const patient = await registerPatient(await login(STAFF.reception.username), w.bole,
    { first: 'Yonas', father: 'Bekele', grandfather: unique('Worku'), dateOfBirth: '1979-07-02', sex: 'MALE' });
  const encounter = await ok('POST', '/api/v1/encounters', await login(STAFF.doctor.username), { patientId: patient.id });

  const store = await signIn(browser, STAFF.store.username);
  const before = await amoxicillinOnShelf(store);

  // The doctor prescribes from the consultation.
  const doctor = await signIn(browser, STAFF.doctor.username);
  await go(doctor, '/consultation/' + encounter.id);
  const panel = doctor.getByRole('region', { name: 'Prescriptions' });
  await expect(panel).toBeVisible();
  await doctor.locator('select[name=rxMedicine]').selectOption({ label: 'Amoxicillin 500 mg capsule' });
  await doctor.locator('input[name=rxDose]').fill('1 capsule');
  await doctor.locator('input[name=rxFrequency]').fill('Three times a day');
  await doctor.locator('input[name=rxDays]').fill('7');
  await doctor.locator('input[name=rxQuantity]').fill('21');
  await panel.getByRole('button', { name: 'Prescribe' }).click();
  await expect(panel.getByText('Waiting for the pharmacist')).toBeVisible({ timeout: 30_000 });

  // The pharmacist verifies, then gives it from the batch expiring first.
  const pharmacist = await signIn(browser, STAFF.pharmacist.username);
  await expect(async () => {
    await go(pharmacist, '/home');
    await go(pharmacist, '/pharmacy');
    await expect(pharmacist.getByRole('button', { name: patient.fullName })).toBeVisible({ timeout: 2_000 });
  }).toPass({ timeout: 30_000 });
  await pharmacist.getByRole('button', { name: patient.fullName }).click();
  const rx = pharmacist.getByRole('region', { name: 'Prescription' });
  await rx.getByRole('button', { name: 'Verify' }).click();
  await expect(rx.getByText(`Verified by ${STAFF.pharmacist.name}`)).toBeVisible();
  const line = rx.getByRole('listitem', { name: 'Amoxicillin 500 mg capsule' });
  await expect(line.getByText('in usable stock')).toContainText('AM-2811');
  await line.locator('input[type=number]').fill('21');
  await rx.locator('input[name=counselled]').check();
  await rx.getByRole('button', { name: 'Dispense' }).click();
  await expect(rx.getByText('Given', { exact: true })).toBeVisible();

  // The doctor sees it was given; the shelf holds 21 fewer.
  await go(doctor, '/queue');
  await go(doctor, '/consultation/' + encounter.id);
  await expect(panel.getByText('Dispensed').first()).toBeVisible();
  expect(await amoxicillinOnShelf(store)).toBe(before - 21);

  // The dispensing is charged at the approved price, and the cashier takes payment.
  await clearCounter(STAFF.cashier2.username);
  const cash = await signIn(browser, STAFF.cashier2.username);
  await openShift(cash, '100');
  const invoice = await waitForLines(cash, 'Not issued', patient.fullName, 1);
  await expect(invoice.locator('tbody tr').first()).toContainText('Amoxicillin 500 mg capsule');
  await expect(invoice.locator('tfoot')).toContainText('262.50');
  await invoice.getByRole('button', { name: 'Issue invoice' }).click();
  await expect(invoice.getByText(/BOLE-INV-\d{4}-\d{6}/)).toBeVisible();
  await invoice.getByLabel('Amount').fill('262.50');
  await invoice.getByLabel('Cash handed over').fill('300');
  await expect(invoice.getByText(/^Change /)).toContainText('37.50');
  await invoice.getByRole('button', { name: 'Take payment' }).click();
  const receipt = cash.getByRole('region', { name: 'Receipt' });
  await expect(receipt).toContainText(/BOLE-RCT-\d{4}-\d{6}/);
  await expect(receipt).toContainText('262.50');

  await cash.getByLabel('Cash counted').fill('362.50');
  await cash.getByRole('button', { name: 'Close shift' }).click();
  await expect(cash.getByRole('status')).toBeVisible();
});
