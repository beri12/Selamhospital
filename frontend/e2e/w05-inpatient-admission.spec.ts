import { test } from '@playwright/test';
import { api, consult, eventually, login, ok, registerPatient, unique } from './support/api';
import { expect, go, signIn } from './support/session';
import { STAFF, world } from './support/world';

/**
 * Brief workflow 5: a doctor asks for admission → the ward nurse admits to a
 * free bed → the patient is moved → the doctor signs the discharge summary →
 * billing clears the bill → the nurse discharges, and the bed goes to cleaning.
 */
test('admit to a free bed, move, sign the summary, clear the bill and discharge', async ({ browser }) => {
  const w = world();
  const patient = await registerPatient(await login(STAFF.reception.username), w.bole,
    { first: 'Almaz', father: 'Tadesse', grandfather: unique('Gebre'), dateOfBirth: '1959-06-21', sex: 'FEMALE' });
  const doctorToken = await login(STAFF.doctor.username);
  const encounter = await consult(await login(STAFF.reception.username), doctorToken, w.departmentId, patient.id);

  // The hospital administrator sets up a ward with two beds.
  const adminToken = await login(STAFF.admin.username);
  const wardName = unique('Medical ward');
  const ward = await eventually('the admission service knows the facility', async () => {
    const r = await api('POST', '/api/v1/wards', adminToken, { name: wardName, wardType: 'MEDICAL', floor: '2' });
    return r.status === 201 ? r.json!.data : undefined;
  });
  await ok('POST', `/api/v1/wards/${ward.id}/beds`, adminToken, { label: 'M1' });
  await ok('POST', `/api/v1/wards/${ward.id}/beds`, adminToken, { label: 'M2' });

  // The doctor asks for admission from the consultation.
  const doctor = await signIn(browser, STAFF.doctor.username);
  await go(doctor, '/consultation/' + encounter.id);
  const panel = doctor.getByRole('region', { name: 'Admission' });
  await panel.getByLabel('Urgency').selectOption('EMERGENCY');
  await panel.getByLabel('Reason for admission').fill('Community-acquired pneumonia, needs IV antibiotics and oxygen');
  await panel.getByRole('button', { name: 'Ask for admission' }).click();
  await expect(panel.getByRole('status')).toContainText('The ward will choose the bed');

  // A nurse cannot ask for admission: that is the doctor's decision.
  const nurseToken = await login(STAFF.nurse.username);
  expect((await api('POST', '/api/v1/admissions/requests', nurseToken, { patientId: patient.id, wardType: 'MEDICAL',
    urgency: 'ROUTINE', reason: 'Asked by the wrong person' })).status).toBe(403);

  // The ward nurse admits to a free bed from the bed board.
  const nurse = await signIn(browser, STAFF.nurse.username);
  await nurse.getByRole('navigation', { name: 'Modules' }).getByRole('link', { name: 'Wards and beds' }).click();
  const waiting = nurse.getByRole('region', { name: 'Waiting for a bed' }).getByRole('listitem', { name: patient.fullName });
  await expect(waiting).toContainText('Emergency');
  await waiting.getByRole('button', { name: 'Find a bed' }).click();
  const wardSection = nurse.getByRole('region', { name: wardName });
  await wardSection.getByRole('listitem', { name: 'Bed M1' }).getByRole('button', { name: 'Admit here' }).click();
  await expect(nurse).toHaveURL(/\/admissions\/[0-9a-f-]{36}/);
  await expect(nurse.getByRole('heading', { name: patient.fullName })).toBeVisible();
  await expect(nurse.getByText(`Now in ${wardName}, bed M1`)).toBeVisible();
  const admissionId = nurse.url().split('/').pop()!;

  // Nobody else can lie in M1 now.
  const other = await registerPatient(await login(STAFF.reception.username), w.bole,
    { first: 'Bekele', father: 'Haile', grandfather: unique('Tola'), dateOfBirth: '1980-01-15', sex: 'MALE' });
  const req = await ok('POST', '/api/v1/admissions/requests', doctorToken, { patientId: other.id, wardType: 'MEDICAL',
    urgency: 'URGENT', reason: 'Diabetic foot, needs IV antibiotics' });
  const m1 = ward.beds?.find?.((b: any) => b.label === 'M1')?.id
    ?? (await ok('GET', '/api/v1/wards', nurseToken)).find((x: any) => x.id === ward.id).beds.find((b: any) => b.label === 'M1').id;
  const taken = await api('POST', '/api/v1/admissions', nurseToken, { requestId: req.id, bedId: m1, admissionType: 'EMERGENCY' });
  expect(taken.status).toBe(409);
  expect(taken.json?.error?.code).toBe('BED_NOT_FREE');
  await ok('POST', `/api/v1/admissions/requests/${req.id}/cancel`, doctorToken, { reason: 'Test patient, not admitted' });

  // Moved nearer the nursing station.
  const move = nurse.getByRole('form', { name: 'Move to another bed' });
  await move.getByLabel('Bed').selectOption({ label: `${wardName}, bed M2` });
  await move.getByLabel('Why').fill('Nearer the nursing station for oxygen checks');
  await move.getByRole('button', { name: 'Move' }).click();
  await expect(nurse.getByText(`Now in ${wardName}, bed M2`)).toBeVisible();
  await expect(nurse.getByText('Nearer the nursing station for oxygen checks')).toBeVisible();
  const discharge = nurse.getByRole('button', { name: 'Discharge', exact: true });
  await expect(discharge, 'no summary, no cleared bill').toBeDisabled();

  // The doctor signs the discharge summary.
  await go(doctor, `/admissions/${admissionId}`);
  await doctor.getByLabel('Discharge summary').fill('Treated with IV ceftriaxone and oxygen; afebrile 48 hours. Home on oral amoxicillin for 5 days; review in clinic in one week.');
  await doctor.getByRole('button', { name: 'Sign summary' }).click();
  await expect(doctor.getByText(`Signed by ${STAFF.doctor.name}`)).toBeVisible();

  // The cashier records the bill as paid; a deferral is not offered to a cashier.
  const cashier = await signIn(browser, STAFF.cashier.username);
  await go(cashier, `/admissions/${admissionId}`);
  await expect(cashier.getByLabel('Basis').locator('option')).toHaveText(['Paid in full']);
  await cashier.getByLabel('Invoice or receipt number').fill('BOLE-INV-2027-000099');
  await cashier.getByRole('button', { name: 'Record' }).click();
  await expect(cashier.getByText(`recorded by ${STAFF.cashier.name}`)).toBeVisible();

  // The nurse discharges; the bed goes to cleaning before anyone else.
  await nurse.reload();
  await expect(discharge).toBeEnabled();
  await discharge.click();
  await expect(nurse.getByText(`Home, discharged by ${STAFF.nurse.name}`)).toBeVisible();
  await nurse.getByRole('link', { name: 'Back to the bed board' }).click();
  const m2 = nurse.getByRole('region', { name: wardName }).getByRole('listitem', { name: 'Bed M2' });
  await expect(m2).toContainText('Being cleaned');
  await m2.getByLabel('Status of bed M2').selectOption('FREE');
  await m2.getByRole('button', { name: 'Save' }).click();
  await expect(nurse.getByRole('status').filter({ hasText: 'Bed M2' })).toContainText('Bed M2 is now free.');
});
