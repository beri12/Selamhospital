import { test } from '@playwright/test';
import { api, consult, eventually, login, registerPatient, unique } from './support/api';
import { expect, go, signIn } from './support/session';
import { STAFF, world } from './support/world';

/** The laboratory copies tests from the starter list and offers them; a doctor finds them and orders several at once. */
test('review starter tests, offer them, and order a panel and a single test together', async ({ browser }) => {
  const shots = process.env.SHOTS;
  const pathologist = await signIn(browser, STAFF.pathologist.username);
  await go(pathologist, '/laboratory/tests');
  await pathologist.getByText('Add from the list of common tests').click();
  await expect(pathologist.getByRole('checkbox', { name: /^Electrolytes/ })).toBeVisible();
  for (const name of ['Electrolytes', 'Potassium', 'C-reactive protein (CRP)']) {
    const box = pathologist.getByRole('checkbox', { name, exact: true });
    // Already there when the test runs again on the same stack.
    if (await box.isVisible() && await box.isEnabled()) await box.check();
  }
  if (shots) await pathologist.screenshot({ path: `${shots}/lab-starter.png` });
  const add = pathologist.getByRole('button', { name: /^Add \d+ to review$/ });
  if (await add.isEnabled()) {
    await add.click();
    await expect(pathologist.getByText(/added, not offered yet/)).toBeVisible();
  }
  for (const name of ['Electrolytes', 'Potassium', 'C-reactive protein (CRP)']) {
    await pathologist.getByRole('button', { name: `Change ${name}`, exact: true }).click();
    await expect(pathologist.locator('input[name=name]')).toHaveValue(name);
    await pathologist.getByRole('checkbox', { name: 'Offered', exact: true }).check();
    if (name === 'Potassium') {
      await pathologist.locator('input[name=loincCode]').fill('2823-4');
      await pathologist.getByRole('button', { name: 'Save changes' }).click();
      await expect(pathologist.getByRole('alert')).toContainText('not a valid one');
      await pathologist.locator('input[name=loincCode]').fill('2823-3');
    }
    if (shots) await pathologist.screenshot({ path: `${shots}/lab-review.png` });
    await pathologist.getByRole('button', { name: 'Save changes' }).click();
    await expect(pathologist.getByText(`${name} saved.`)).toBeVisible();
    await pathologist.getByRole('checkbox', { name: /Only those not offered/ }).uncheck();
  }

  const reception = await login(STAFF.reception.username);
  const patient = await registerPatient(reception, world().bole,
    { first: 'Hana', father: 'Girma', grandfather: unique('Wolde'), dateOfBirth: '1980-05-02', sex: 'FEMALE' });
  const doctorToken = await login(STAFF.doctor.username);
  const encounter = await consult(reception, doctorToken, world().departmentId, patient.id);
  const doctor = await signIn(browser, STAFF.doctor.username);
  await go(doctor, '/consultation/' + encounter.id);
  const panel = doctor.getByRole('region', { name: 'Laboratory' });
  await panel.getByRole('button', { name: 'Order tests' }).click();
  const search = panel.getByRole('searchbox', { name: 'Search tests' });
  await search.fill('potasium');
  await expect(panel.getByText('Nothing matches exactly')).toBeVisible();
  await panel.getByRole('button', { name: 'Add Potassium' }).click();
  await search.fill('electrolytes');
  await expect(panel.getByText('Also measured in Electrolytes')).toBeVisible();
  await panel.getByRole('button', { name: 'Add Electrolytes' }).click();
  await expect(panel.getByText('Electrolytes already measures Potassium, so it was taken off.')).toBeVisible();
  await search.fill('crp');
  await panel.getByRole('button', { name: 'Add C-reactive protein (CRP)' }).click();
  await panel.locator('input[name=labIndication]').fill('Vomiting for two days');
  if (shots) await panel.screenshot({ path: `${shots}/lab-order.png` });
  await panel.getByRole('button', { name: 'Order 2 tests' }).click();
  await expect(panel.getByText('To collect')).toHaveCount(2, { timeout: 30_000 });
  const orders = await eventually('both orders in the laboratory', async () => {
    const found = (await api('GET', '/api/v1/lab/orders?encounterId=' + encounter.id, doctorToken)).json!.data;
    return found.length === 2 ? found : null;
  });
  expect(orders.map((o: { testCode: string }) => o.testCode).sort()).toEqual(['CRP', 'LYTES']);

  // Often ordered now, so it is offered first; and the top search leads to what the test needs.
  await doctor.getByRole('combobox', { name: /Search/ }).fill('C-reactive');
  await doctor.getByRole('option', { name: /C-reactive protein/ }).click();
  await expect(doctor.getByRole('heading', { name: 'Laboratory tests' })).toBeVisible();
  await expect(doctor.getByRole('listitem', { name: 'C-reactive protein (CRP)' })).toContainText('Serum separator tube');
  await doctor.getByRole('searchbox', { name: 'Search tests' }).fill('');
  await expect(doctor.getByText('Your favourites and the tests you order most')).toBeVisible();
  if (shots) await doctor.screenshot({ path: `${shots}/lab-examinations.png` });
});
