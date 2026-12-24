import { test } from '@playwright/test';
import { api, consult, eventually, login, ok, registerPatient, unique } from './support/api';
import { clearCounter, openShift, waitForLines } from './support/cashier';
import { expect, signIn } from './support/session';
import { STAFF, world } from './support/world';

/** Brief workflow 7: invoice generation → itemised billing → split payment → receipt → reconciliation. */
test('itemised invoice paid in cash and by bank transfer, then the drawer reconciled', async ({ browser }) => {
  const w = world();
  const patient = await registerPatient(await login(STAFF.reception.username), w.bole,
    { first: 'Hiwot', father: 'Desta', grandfather: unique('Kassa'), dateOfBirth: '1990-01-09', sex: 'FEMALE' });
  const doctorToken = await login(STAFF.doctor.username);
  const encounter = await consult(await login(STAFF.reception.username), doctorToken, w.departmentId, patient.id);
  await eventually('the laboratory order', async () => {
    const r = await api('POST', `/api/v1/encounters/${encounter.id}/orders`, doctorToken,
      { orderType: 'LABORATORY', itemCode: 'CBC', itemName: 'Complete blood count', priority: 'ROUTINE' });
    return r.status === 200 || r.status === 201;
  });

  await clearCounter(STAFF.cashier.username);
  const cash = await signIn(browser, STAFF.cashier.username);
  await expect(cash).toHaveURL(/\/billing$/);
  await openShift(cash, '200');

  // The order's charge is already on the open invoice; the consultation is added at the counter.
  let invoice = await waitForLines(cash, 'Not issued', patient.fullName, 1);
  await expect(invoice.locator('tbody tr').first()).toContainText('Complete blood count');
  await invoice.getByLabel('Service').selectOption('CONSULT-GP');
  await invoice.getByRole('button', { name: 'Add charge' }).click();
  await expect(invoice.getByText('General consultation', { exact: true })).toBeVisible();
  await expect(invoice.locator('tbody tr')).toHaveCount(2);
  await expect(invoice.locator('tfoot')).toContainText('300.00');

  await invoice.getByRole('button', { name: 'Issue invoice' }).click();
  await expect(invoice.getByText(/BOLE-INV-\d{4}-\d{6}/)).toBeVisible();
  // Issued lines are frozen: no more charges at the counter.
  await expect(invoice.getByRole('button', { name: 'Add charge' })).toHaveCount(0);

  // First part in cash, with change.
  await invoice.getByLabel('Amount').fill('120');
  await invoice.getByLabel('Cash handed over').fill('200');
  await expect(invoice.getByText(/^Change /)).toContainText('80.00');
  await invoice.getByRole('button', { name: 'Take payment' }).click();
  const receipt = cash.getByRole('region', { name: 'Receipt' });
  await expect(receipt).toContainText(/BOLE-RCT-\d{4}-\d{6}/);
  const firstReceipt = (await receipt.innerText()).match(/BOLE-RCT-\d{4}-\d{6}/)![0];
  await expect(receipt.getByText('Still owed').locator('..')).toContainText('180.00');
  await receipt.getByRole('button', { name: 'Close' }).click();

  // Telebirr is not connected, and says so rather than pretending.
  await invoice.getByText('Telebirr', { exact: true }).click();
  await invoice.getByLabel('Amount').fill('180');
  await invoice.getByRole('button', { name: 'Take payment' }).click();
  await expect(cash.getByRole('alert')).toBeVisible();

  // The rest by bank transfer, with its reference.
  await invoice.getByText('Bank transfer', { exact: true }).click();
  await invoice.getByLabel('Amount').fill('180');
  await invoice.getByLabel('Bank reference').fill('CBE-' + Date.now());
  await invoice.getByRole('button', { name: 'Take payment' }).click();
  await expect(receipt).toContainText(/BOLE-RCT-\d{4}-\d{6}/);
  expect((await receipt.innerText()).match(/BOLE-RCT-\d{4}-\d{6}/)![0]).not.toBe(firstReceipt);
  await receipt.getByRole('button', { name: 'Close' }).click();
  await expect(invoice.getByText('Paid', { exact: true }).first()).toBeVisible();

  // Reconciliation: the drawer should hold the float and the cash taken, 320.00; it holds 315.00.
  await expect(cash.getByRole('region', { name: 'Shift' })).toContainText('320.00');
  await cash.getByLabel('Cash counted').fill('315');
  await expect(cash.getByRole('button', { name: 'Close shift' })).toBeDisabled();
  await cash.getByLabel(/What explains the difference/).fill('Gave 5 birr too much change');
  await cash.getByRole('button', { name: 'Close shift' }).click();
  await expect(cash.getByRole('status')).toBeVisible();

  // The accountant sees the closed shift with its variance and its totals by method.
  const shifts = await ok<any[]>('GET', '/api/v1/billing/shifts', await login(STAFF.accountant.username));
  const closed = shifts.find((s) => s.openedByName === STAFF.cashier.name && s.status === 'CLOSED' && s.varianceNote === 'Gave 5 birr too much change');
  expect(closed, 'the closed shift in the accountant\'s list').toBeTruthy();
  expect(Number(closed.variance)).toBe(-5);
  expect(Number(closed.expectedCash)).toBe(320);
  const byMethod = Object.fromEntries(closed.totals.map((t: any) => [t.method, Number(t.amount)]));
  expect(byMethod).toMatchObject({ CASH: 120, BANK_TRANSFER: 180 });

  // A doctor may not read invoices.
  expect((await api('GET', '/api/v1/billing/invoices', doctorToken)).status).toBe(403);
});
