import { test } from '@playwright/test';
import { login, registerPatient, unique } from './support/api';
import { expect, go, rowOf, signIn } from './support/session';
import { STAFF, world } from './support/world';

/** Brief workflow 2: book appointment → patient arrives → triage → doctor consultation. */
test('book, check in, triage and consult', async ({ browser }) => {
  const w = world();
  const patient = await registerPatient(await login(STAFF.reception.username), w.bole,
    { first: 'Almaz', father: 'Getachew', grandfather: unique('Bekele'), dateOfBirth: '1975-05-20', sex: 'FEMALE' });

  // Reception books the doctor's first free slot today, then checks the patient in when she arrives.
  const desk = await signIn(browser, STAFF.reception.username);
  await desk.getByRole('navigation', { name: 'Modules' }).getByRole('link', { name: 'Appointments' }).click();
  await desk.locator('select[name=doctor]').selectOption({ label: STAFF.doctor.name });
  const free = desk.locator('button:not([disabled])', { hasText: /^\s*\d\d:\d\d\s*$/ }).first();
  await expect(free, 'a free slot today (sessions run 00:00 to 23:45)').toBeVisible();
  const slot = (await free.innerText()).trim();
  await free.click();
  await desk.getByLabel('Patient: name, phone or MRN').fill(patient.fullName.split(' ')[2]);
  await desk.getByRole('button', { name: 'Find' }).click();
  await desk.getByRole('button', { name: new RegExp(patient.fullName) }).click();
  await desk.getByLabel('Reason (optional, seen by clinic staff)').fill('Headache for a week');
  await desk.getByRole('button', { name: 'Book', exact: true }).click();
  await expect(desk.getByRole('status').filter({ hasText: 'Booked' })).toBeVisible();
  await expect(desk.getByRole('button', { name: `${slot} · booked` })).toBeDisabled();

  await desk.getByRole('button', { name: 'Check in' }).click();
  const checkedIn = desk.getByRole('status').filter({ hasText: 'Ticket' });
  await expect(checkedIn).toBeVisible();
  const ticket = (await checkedIn.innerText()).match(/OPDGEN-\d{3}/)?.[0];
  expect(ticket, 'ticket number on check-in').toBeTruthy();

  // The nurse sees the ticket on her board and triages it.
  const nurse = await signIn(browser, STAFF.nurse.username);
  await expect(rowOf(nurse, patient.fullName)).toContainText('Not triaged');
  await nurse.getByRole('link', { name: `Triage ticket ${ticket}` }).click();
  await expect(nurse).toHaveURL(/\/triage\?/);
  await expect(nurse.getByText(`Ticket ${ticket}`)).toBeVisible();
  await nurse.getByLabel('Chief complaint').fill('Headache for a week, worse in the mornings');
  await nurse.getByLabel('Pulse (/min)').fill('84');
  await nurse.getByLabel('Systolic BP (mmHg)').fill('168');
  await nurse.getByLabel('Diastolic BP (mmHg)').fill('104');
  await nurse.locator('label', { hasText: /^\s*Yellow\s*$/ }).click();
  await nurse.getByRole('button', { name: 'Record triage' }).click();
  await expect(nurse.getByRole('status').filter({ hasText: 'Recorded' })).toBeVisible();

  // The doctor's board shows the triage level; the doctor calls the patient in and opens the consultation.
  const doctor = await signIn(browser, STAFF.doctor.username);
  await expect(doctor).toHaveURL(/\/queue$/);
  const row = rowOf(doctor, patient.fullName);
  await expect(row).toContainText('Yellow');
  await doctor.getByLabel('My room').fill('R4');
  await row.getByRole('button', { name: 'Call' }).click();
  await expect(row).toContainText('Called · R4');
  await row.getByRole('button', { name: 'In room' }).click();
  await doctor.getByRole('link', { name: `Consult ticket ${ticket}` }).click();
  await expect(doctor).toHaveURL(/\/consultation\/[0-9a-f-]{36}$/);
  const consultation = new URL(doctor.url()).pathname;

  // The nurse's triage is at the top of the consultation.
  await expect(doctor.getByLabel('Triage')).toContainText('Headache for a week');
  await expect(doctor.getByLabel('Triage')).toContainText('168');

  await doctor.getByLabel('History', { exact: true }).fill('Morning headaches for a week. No visual change. Not on treatment.');
  await doctor.getByRole('button', { name: 'Save history' }).click();
  await expect(doctor.getByText('Saved, version 1')).toBeVisible();
  await doctor.getByLabel('Plan', { exact: true }).fill('Start amlodipine 5 mg daily. Review in two weeks.');
  await doctor.getByRole('button', { name: 'Save plan' }).click();
  await expect(doctor.getByText('Saved, version 1')).toHaveCount(2);
  await doctor.getByLabel('Code', { exact: true }).fill('BA00');
  await doctor.getByLabel('Diagnosis', { exact: true }).fill('Essential hypertension');
  await doctor.getByRole('button', { name: 'Add diagnosis' }).click();
  await expect(doctor.getByRole('button', { name: 'Withdraw BA00' })).toBeVisible();
  await doctor.getByLabel('I have reviewed this consultation and it is complete and correct.').check();
  await doctor.getByRole('button', { name: 'Sign consultation' }).click();
  await expect(doctor.getByText(/^Signed /)).toBeVisible();
  // Signed is final: the sections are no longer editable.
  await expect(doctor.locator('textarea[aria-label="History"]')).toHaveCount(0);

  // The visit ends on the board.
  await go(doctor, '/queue');
  await rowOf(doctor, patient.fullName).getByRole('button', { name: 'Finished' }).click();
  await expect(rowOf(doctor, patient.fullName)).toHaveCount(0);

  // The signed consultation stays readable at its address.
  await go(doctor, consultation);
  await expect(doctor.getByText(/^Signed /)).toBeVisible();
});
