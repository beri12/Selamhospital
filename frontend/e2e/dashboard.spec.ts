import { expect, test } from '@playwright/test';
import { api, clinicToday, login, ok, registerPatient, unique } from './support/api';
import { signIn } from './support/session';
import { STAFF, world } from './support/world';

/** The dashboard and the shell: real counts, real records behind every link, and only the modules a role opens. */
test('the doctor sees today, finds a patient and opens the record; other roles see their own modules only', async ({ browser }) => {
  const w = world();
  const desk = await login(STAFF.reception.username);
  const doctorToken = await login(STAFF.doctor.username);
  const patient = await registerPatient(desk, w.bole,
    { first: 'Selam', father: 'Tadesse', grandfather: unique('Mamo'), dateOfBirth: '1979-02-08', sex: 'FEMALE' });
  const day = await ok('GET', `/api/v1/doctors/${w.doctorId}/day?date=${clinicToday()}`, desk);
  const slot = day.slots.filter((s: any) => s.state === 'FREE').pop();
  const booking = await ok('POST', '/api/v1/appointments', desk, { patientId: patient.id, doctorId: w.doctorId, start: slot.start, type: 'FOLLOW_UP', reason: null });
  const mine = (await ok<any[]>('GET', `/api/v1/appointments/mine?date=${clinicToday()}`, doctorToken))
    .filter((a) => a.status !== 'CANCELLED' && a.status !== 'DID_NOT_ATTEND');
  // The whole facility's list stays with the desk.
  expect((await api('GET', `/api/v1/appointments?date=${clinicToday()}`, doctorToken)).status).toBe(403);

  const doctor = await signIn(browser, STAFF.doctor.username, undefined, false);
  await expect(doctor.getByRole('heading', { level: 1 })).toContainText(STAFF.doctor.name);
  await expect(doctor.getByTestId('tile-patients')).toContainText(String(mine.length));

  // Another day's schedule, and back.
  const calendar = doctor.getByRole('region', { name: 'Calendar' });
  await calendar.getByRole('button', { name: 'Next month' }).click();
  await calendar.getByRole('button', { name: /\b15 / }).click();
  await expect(doctor.getByRole('heading', { name: /^Schedule, / })).toBeVisible();
  await calendar.getByRole('button', { name: 'Go to today' }).click();
  await expect(doctor.getByRole('heading', { name: "Today's schedule" })).toBeVisible();

  // The search finds the patient, from the keyboard alone.
  await doctor.keyboard.press('Control+k');
  const search = doctor.getByRole('combobox', { name: /^Search/ });
  await expect(search).toBeFocused();
  await search.fill(patient.fullName.split(' ')[2]);
  await expect(doctor.getByRole('option', { name: patient.fullName }).first()).toBeVisible();
  await search.press('Enter');
  await expect(doctor).toHaveURL(new RegExp(`/patients/${patient.id}$`));
  await expect(doctor.getByTestId('patient-name')).toHaveText(patient.fullName);

  // The panels under the buttons open, close on Escape, and hold what the role may do.
  const modules = doctor.getByRole('navigation', { name: 'Modules' });
  await expect(modules.getByRole('link', { name: 'Consultations' })).toBeVisible();
  for (const hidden of ['Staff', 'Prescriptions', 'Billing', 'Registration']) {
    await expect(modules.getByRole('link', { name: hidden })).toHaveCount(0);
  }
  await doctor.getByRole('button', { name: 'Create' }).click();
  await expect(doctor.getByRole('link', { name: 'Give a task' })).toBeVisible();
  await expect(doctor.getByRole('link', { name: 'Register a patient' })).toHaveCount(0);
  await doctor.keyboard.press('Escape');
  await doctor.getByRole('button', { name: /^Notifications/ }).click();
  await expect(doctor.getByRole('heading', { name: 'Notifications' })).toBeVisible();
  await doctor.keyboard.press('Escape');
  await expect(doctor.getByRole('heading', { name: 'Notifications' })).toHaveCount(0);

  // On a small screen the sidebar is a drawer that closes behind the person.
  await doctor.setViewportSize({ width: 800, height: 900 });
  await expect(modules).toHaveCount(0);
  await doctor.getByRole('button', { name: 'Menu' }).click();
  await modules.getByRole('link', { name: 'Consultations' }).click();
  await expect(doctor).toHaveURL(/\/consultations$/);
  await expect(modules).toHaveCount(0);
  await doctor.getByRole('button', { name: /^Account of/ }).click();
  await doctor.getByRole('button', { name: 'Sign out' }).click();
  await expect(doctor).toHaveURL(/\/sign-in/);

  const admin = await signIn(browser, STAFF.admin.username, undefined, false);
  await admin.getByRole('navigation', { name: 'Modules' }).getByRole('link', { name: 'Staff' }).click();
  await admin.getByLabel('Name or username').fill(STAFF.doctor.username);
  await admin.getByRole('button', { name: 'Find staff' }).click();
  await expect(admin.getByRole('row', { name: new RegExp(STAFF.doctor.name) })).toContainText('Doctor');
  await admin.getByRole('button', { name: 'Create' }).click();
  await admin.getByRole('link', { name: 'Register a patient' }).click();
  await expect(admin).toHaveURL(/\/reception$/);

  // The day is left as it was found, for the workflows that book and check in after this one.
  await ok('POST', `/api/v1/appointments/${booking.id}/cancel`, await login(STAFF.reception.username), { reason: 'Test finished' });
});
