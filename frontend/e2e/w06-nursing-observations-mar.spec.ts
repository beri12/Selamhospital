import { test } from '@playwright/test';
import { api, eventually, login, ok, registerPatient, unique } from './support/api';
import { expect, signIn } from './support/session';
import { STAFF, world } from './support/world';

/**
 * Brief workflow 6: an admitted patient's ward round order → observations
 * scored for early warning on the ward → the nurse gives the medicine against
 * the administration record, and a second dose within the hour is stopped.
 *
 * The patient never had a queue ticket: the doctor and the nurse are in the
 * care team only because the admission service's event reached the clinical
 * service.
 */
test('observations scored on the ward, and a medicine given against the record', async ({ browser }) => {
  const w = world();
  const patient = await registerPatient(await login(STAFF.reception.username), w.bole,
    { first: 'Hirut', father: 'Wolde', grandfather: unique('Kassa'), dateOfBirth: '1951-03-09', sex: 'FEMALE' });
  const doctorToken = await login(STAFF.doctor.username);
  const nurseToken = await login(STAFF.nurse.username);
  const adminToken = await login(STAFF.admin.username);

  // Admitted, as workflow 5 does it.
  const ward = await eventually('the admission service knows the facility', async () => {
    const r = await api('POST', '/api/v1/wards', adminToken, { name: unique('Ward'), wardType: 'MEDICAL' });
    return r.status === 201 ? r.json!.data : undefined;
  });
  const withBed = await ok('POST', `/api/v1/wards/${ward.id}/beds`, adminToken, { label: 'N1' });
  const request = await ok('POST', '/api/v1/admissions/requests', doctorToken, { patientId: patient.id,
    wardType: 'MEDICAL', urgency: 'URGENT', reason: 'Pneumonia in an elderly patient, IV fluids and antibiotics' });
  await ok('POST', '/api/v1/admissions', nurseToken, { requestId: request.id, bedId: withBed.beds[0].id,
    admissionType: 'EMERGENCY' });

  // The ward round: an inpatient encounter and an antibiotic order.
  const encounter = await eventually('the clinical service sees the admission', async () => {
    const r = await api('POST', '/api/v1/encounters', doctorToken, { patientId: patient.id, encounterType: 'INPATIENT' });
    return r.status === 201 || r.status === 200 ? r.json!.data : undefined;
  });
  await ok('POST', `/api/v1/encounters/${encounter.id}/orders`, doctorToken, { orderType: 'MEDICATION',
    itemCode: 'AMOX500', itemName: 'Amoxicillin 500 mg capsule', priority: 'URGENT', dose: '500 mg', route: 'ORAL',
    frequency: 'Three times a day', durationDays: 5, quantity: 15 });

  // A doctor may chart observations, but gives no medicines.
  expect((await api('POST', `/api/v1/nursing/patients/${patient.id}/administrations`, doctorToken, {
    orderId: '00000000-0000-0000-0000-000000000000', idempotencyKey: unique('key'), outcome: 'GIVEN',
    administeredAt: new Date().toISOString() })).status).toBe(403);

  const nurse = await signIn(browser, STAFF.nurse.username);
  await nurse.getByRole('navigation', { name: 'Modules' }).getByRole('link', { name: 'Nursing station' }).click();
  const row = nurse.getByRole('listitem', { name: patient.fullName });
  await expect(row).toContainText('No observations this stay');
  await row.getByRole('link', { name: patient.fullName }).click();
  await expect(nurse.getByRole('heading', { name: patient.fullName })).toBeVisible();

  // Observations: a deteriorating patient scores high, and the screen says to escalate.
  const form = nurse.getByRole('form', { name: 'New observations' });
  await form.getByLabel('Respiratory rate').fill('25');
  await form.getByLabel('SpO₂ %').fill('92');
  await form.getByLabel('Breathing').selectOption({ label: 'Oxygen' });
  await form.getByLabel('Systolic BP').fill('98');
  await form.getByLabel('Diastolic BP').fill('60');
  await form.getByLabel('Pulse').fill('118');
  await form.getByLabel('Consciousness').selectOption({ label: 'Alert' });
  await form.getByLabel('Temperature °C').fill('38.6');
  await form.getByRole('button', { name: 'Record observations' }).click();
  // RR 25 → 3, SpO2 92 → 2, oxygen → 2, SBP 98 → 2, pulse 118 → 2, alert → 0, 38.6 → 1: 12.
  const status = nurse.getByRole('status').filter({ hasText: 'Early warning score' });
  await expect(status).toContainText('Early warning score 12: High: emergency response');
  await expect(status).toContainText('Escalate');
  await expect(nurse.getByRole('region', { name: 'Observations' }).getByRole('row')).toHaveCount(2);

  // The medicine is given against the record, with the ordered dose.
  const mar = nurse.getByRole('region', { name: 'Medication administration record' });
  const amox = mar.getByRole('article', { name: 'Amoxicillin 500 mg capsule' });
  await expect(amox).toContainText('Not given yet this stay');
  await amox.getByRole('button', { name: 'Give', exact: true }).click();
  await expect(amox.getByLabel('Dose given')).toHaveValue('500 mg');
  await amox.getByRole('button', { name: 'Record as given' }).click();
  await expect(nurse.getByRole('status').filter({ hasText: 'recorded' })).toContainText('Amoxicillin 500 mg capsule recorded.');
  await expect(amox).toContainText(`Given 500 mg by ${STAFF.nurse.name}`);

  // A second dose within the hour is stopped until a reason is written.
  await amox.getByRole('button', { name: 'Give', exact: true }).click();
  await amox.getByRole('button', { name: 'Record as given' }).click();
  await expect(nurse.getByRole('alert')).toContainText('less than an hour ago');
  await expect(amox.getByLabel('Why it is due again')).toBeVisible();
  await amox.getByRole('button', { name: 'Cancel' }).click();

  // The station now puts the patient's high score first.
  await nurse.getByRole('link', { name: 'Back to the nursing station' }).click();
  await expect(nurse.getByRole('listitem', { name: patient.fullName })).toContainText('Score 12 · High: emergency response');
});
