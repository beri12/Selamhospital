import { expect, test } from '@playwright/test';
import { consult, login, registerPatient, unique } from './support/api';
import { go, signIn } from './support/session';
import { STAFF, world } from './support/world';

const inDays = (n: number) => new Intl.DateTimeFormat('en-CA', { timeZone: 'Africa/Addis_Ababa' }).format(new Date(Date.now() + n * 86_400_000));

/** A plan from the consultation, through the nurse's progress and a review, to its outcome. */
test('a doctor plans a treatment, a nurse reports on it, and the doctor reviews and completes it', async ({ browser }) => {
  const w = world();
  const deskToken = await login(STAFF.reception.username);
  const patient = await registerPatient(deskToken, w.bole,
    { first: 'Tigist', father: 'Mamo', grandfather: unique('Desta'), dateOfBirth: '1969-02-11', sex: 'FEMALE' });
  const doctorToken = await login(STAFF.doctor.username);
  const encounter = await consult(deskToken, doctorToken, w.departmentId, patient.id);

  const doctor = await signIn(browser, STAFF.doctor.username, undefined, false);
  await go(doctor, `/consultation/${encounter.id}`);
  const panel = doctor.getByRole('region', { name: 'Treatment plans' });
  await expect(panel).toContainText('None at this facility');
  await panel.getByRole('link', { name: 'Start a plan' }).click();
  await expect(doctor.getByText(`For ${patient.fullName}`)).toBeVisible();
  await expect(doctor.getByRole('button', { name: 'Start the plan' })).toBeDisabled();
  await doctor.getByLabel('Problem being treated').fill('Hypertension');
  await doctor.getByLabel('Review on').fill(inDays(0));
  await doctor.getByRole('group', { name: 'Goal 1' }).getByLabel('Goal').fill('Blood pressure below 140/90');
  await doctor.getByRole('group', { name: 'Goal 1' }).getByLabel('By (optional)').fill(inDays(60));
  const first = doctor.getByRole('group', { name: 'Step 1' });
  await first.getByLabel('Kind').selectOption('MONITORING');
  await first.getByLabel('What').fill('Check blood pressure');
  await first.getByLabel('How often (optional)').fill('Every week');
  await first.getByLabel('Who').selectOption('NURSE');
  await doctor.getByRole('button', { name: 'Add a step' }).click();
  await doctor.getByRole('group', { name: 'Step 2' }).getByLabel('What').fill('Low-salt diet');
  await doctor.getByRole('group', { name: 'Step 2' }).getByLabel('Who').selectOption('PATIENT');
  await doctor.screenshot({ path: `${process.env['SHOTS'] ?? 'test-results'}/plan-form.png`, fullPage: true });
  await doctor.getByRole('button', { name: 'Start the plan' }).click();
  await expect(doctor.getByRole('heading', { name: 'Hypertension' })).toBeVisible();
  await expect(doctor.getByText('Review due today')).toBeVisible();

  // The nurse finds it on the patient's record, reports, and finishes a step, but cannot change the plan.
  const nurse = await signIn(browser, STAFF.nurse.username, undefined, false);
  await go(nurse, `/patients/${patient.id}`);
  await nurse.getByRole('region', { name: 'Treatment plans' }).getByRole('link', { name: /Hypertension/ }).click();
  await expect(nurse.getByRole('button', { name: 'Review' })).toHaveCount(0);
  await expect(nurse.getByRole('button', { name: 'Add a goal' })).toHaveCount(0);
  await nurse.getByRole('button', { name: 'Add progress' }).click();
  await nurse.getByLabel('How is it going?').fill('BP 138/86, takes her tablets every day');
  await nurse.getByRole('button', { name: 'Save progress' }).click();
  await expect(nurse.getByRole('region', { name: 'History' })).toContainText('BP 138/86');
  await nurse.getByRole('article', { name: 'Low-salt diet' }).getByRole('button', { name: 'Done' }).click();
  await expect(nurse.getByRole('article', { name: 'Low-salt diet' })).toContainText(STAFF.nurse.name);

  // The review is due today: it is in the doctor's list, first.
  await doctor.getByRole('navigation', { name: 'Modules' }).getByRole('link', { name: /^Treatment plans/ }).click();
  const row = doctor.getByTestId('plan').filter({ hasText: patient.fullName });
  await expect(row).toContainText('Review due today');
  await doctor.screenshot({ path: `${process.env['SHOTS'] ?? 'test-results'}/plan-list.png`, fullPage: true });
  await row.click();
  await expect(doctor.getByRole('region', { name: 'History' })).toContainText('BP 138/86');
  await doctor.getByRole('button', { name: 'Review', exact: true }).click();
  await doctor.getByLabel('What did the review find?').fill('At goal on one tablet');
  await doctor.getByLabel('Next review').fill(inDays(30));
  await doctor.getByRole('button', { name: 'Save review' }).click();
  await expect(doctor.getByText('Review due today')).toHaveCount(0);

  // Completing waits for an answer to every goal.
  await doctor.getByRole('button', { name: 'Close the plan' }).click();
  await doctor.getByLabel('Outcome').fill('Controlled; yearly check');
  await expect(doctor.getByRole('button', { name: 'Close the plan for good' })).toBeDisabled();
  await doctor.getByRole('button', { name: 'Cancel' }).click();
  await doctor.getByRole('article', { name: 'Blood pressure below 140/90' }).getByRole('button', { name: 'Met', exact: true }).click();
  await doctor.screenshot({ path: `${process.env['SHOTS'] ?? 'test-results'}/plan.png`, fullPage: true });
  await doctor.getByRole('button', { name: 'Close the plan' }).click();
  await doctor.getByLabel('Outcome').fill('Controlled; yearly check');
  await doctor.getByRole('button', { name: 'Close the plan for good' }).click();
  await expect(doctor.getByText('Controlled; yearly check').first()).toBeVisible();
  await expect(doctor.getByRole('button', { name: 'Add progress' })).toHaveCount(0);
  await nurse.screenshot({ path: `${process.env['SHOTS'] ?? 'test-results'}/plan-nurse.png`, fullPage: true });
  await go(nurse, `/patients/${patient.id}`);
  await expect(nurse.getByRole('region', { name: 'Treatment plans' })).toContainText('Completed');
  await nurse.screenshot({ path: `${process.env['SHOTS'] ?? 'test-results'}/plan-record.png`, fullPage: true });

  // A patient the doctor is not caring for: the panel says so and offers the emergency route.
  const stranger = await registerPatient(deskToken, w.bole,
    { first: 'Yonas', father: 'Girma', grandfather: unique('Tadesse'), dateOfBirth: '1980-07-01', sex: 'MALE' });
  await go(doctor, `/patients/${stranger.id}`);
  const closed = doctor.getByRole('region', { name: 'Treatment plans' });
  await expect(closed).toContainText('Plans open to the clinicians caring for the patient');
  await closed.getByRole('button', { name: 'Open in an emergency' }).click();
  await doctor.getByLabel('Why do you need the record now?').fill('Unconscious in the emergency room, no relatives');
  await closed.getByRole('button', { name: 'Open in an emergency' }).click();
  await expect(closed).toContainText('None at this facility');
});
