import { test } from '@playwright/test';
import { api, consult, login, ok, registerPatient, unique } from './support/api';
import { expect, go, signIn } from './support/session';
import { STAFF, world } from './support/world';

/** Brief workflow 4: doctor creates laboratory order → specimen collection → result entry → approval → doctor review. */
test('order, collect, result, verify and review a blood count', async ({ browser }) => {
  const w = world();
  const patient = await registerPatient(await login(STAFF.reception.username), w.bole,
    { first: 'Tesfaye', father: 'Mulugeta', grandfather: unique('Abebe'), dateOfBirth: '1968-11-02', sex: 'MALE' });
  const doctorToken = await login(STAFF.doctor.username);
  const encounter = await consult(await login(STAFF.reception.username), doctorToken, w.departmentId, patient.id);

  // The doctor orders the test from the consultation.
  const doctor = await signIn(browser, STAFF.doctor.username);
  await go(doctor, '/consultation/' + encounter.id);
  const panel = doctor.getByRole('region', { name: 'Laboratory' });
  await expect(panel).toBeVisible();
  await panel.getByRole('button', { name: 'Order tests' }).click();
  await panel.getByRole('searchbox', { name: 'Search tests' }).fill('CBC');
  await panel.getByRole('button', { name: 'Add Complete blood count' }).click();
  await panel.locator('input[name=labIndication]').fill('Tired for a month');
  await panel.getByRole('button', { name: 'Order test', exact: true }).click();
  await expect(panel.getByText('To collect')).toBeVisible({ timeout: 30_000 });

  // The nurse checks who the patient is and collects; the laboratory issues the tube's barcode.
  const nurse = await signIn(browser, STAFF.nurse.username);
  await go(nurse, '/laboratory');
  await nurse.getByRole('button', { name: patient.fullName }).click();
  const collect = nurse.getByRole('region', { name: 'Collect' });
  await expect(collect.getByText('For: Tired for a month')).toBeVisible();
  const taken = collect.getByRole('button', { name: 'Specimen collected' });
  await collect.locator('input[name=nameConfirmed]').check();
  await expect(taken).toBeDisabled();
  await collect.locator('input[name=dateOfBirth]').fill('1968-11-03');
  await taken.click();
  await expect(nurse.getByRole('alert')).toContainText('not the one on the record');
  await collect.locator('input[name=dateOfBirth]').fill('1968-11-02');
  await taken.click();
  const barcode = (await nurse.locator('ul[aria-label="Collected specimens"] .font-mono').first().innerText()).trim();
  expect(barcode).toMatch(/^BOLE/);

  // The technician scans it in and enters the result; it is flagged against the adult male range.
  const tech = await signIn(browser, STAFF.labTech.username);
  await tech.getByRole('tab', { name: 'To receive' }).click();
  await tech.locator('input[name=barcode]').fill(barcode);
  await tech.locator('input[name=barcode]').press('Enter');
  await expect(tech.getByText('Enter results')).toBeVisible();
  await tech.locator('input[name=v-HGB]').fill('11.2');
  await tech.getByRole('button', { name: 'Save results' }).click();
  await expect(tech.getByText('Low', { exact: true }).first()).toBeVisible();
  // Entering is not releasing: the technician has no verify button, and the doctor sees nothing yet.
  await expect(tech.getByRole('button', { name: 'Verify and release' })).toHaveCount(0);
  const early = await api('GET', '/api/v1/lab/orders?encounterId=' + encounter.id, doctorToken);
  expect(early.json!.data[0].results).toHaveLength(0);

  // The pathologist verifies and releases.
  const pathologist = await signIn(browser, STAFF.pathologist.username);
  await go(pathologist, '/laboratory');
  await pathologist.getByRole('tab', { name: 'To verify' }).click();
  await pathologist.getByRole('button', { name: patient.fullName }).click();
  await pathologist.getByRole('button', { name: 'Verify and release' }).click();
  await expect(pathologist.getByText(`Verified by ${STAFF.pathologist.name}`)).toBeVisible();

  // The doctor reads it in the consultation and records the review.
  await go(doctor, '/queue');
  await go(doctor, '/consultation/' + encounter.id);
  await expect(panel.getByText('11.2')).toBeVisible();
  await expect(panel.getByText('Low', { exact: true }).first()).toBeVisible();
  await panel.getByRole('button', { name: 'I have seen these results' }).click();
  await expect(panel.getByText(`Seen by ${STAFF.doctor.name}`)).toBeVisible();
});
