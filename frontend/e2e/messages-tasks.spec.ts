import { expect, test } from '@playwright/test';
import { api, login, registerPatient, unique } from './support/api';
import { signIn } from './support/session';
import { STAFF, world } from './support/world';

/** Two people at two workstations: a message and its answer, then a task a role takes, hands over and finishes. */
test('a doctor writes to a nurse about a patient, gives the nurses a task, and sees it done', async ({ browser }) => {
  const w = world();
  const patient = await registerPatient(await login(STAFF.reception.username), w.bole,
    { first: 'Aster', father: 'Kebede', grandfather: unique('Alemu'), dateOfBirth: '1966-05-14', sex: 'FEMALE' });
  const tag = unique('');
  const doctor = await signIn(browser, STAFF.doctor.username, undefined, false);
  const nurse = await signIn(browser, STAFF.nurse.username, undefined, false);

  await doctor.getByRole('button', { name: 'Create' }).click();
  await doctor.getByRole('link', { name: 'Write a message' }).click();
  await doctor.getByLabel('Find a colleague by name or job').fill('nurse');
  await doctor.getByRole('checkbox', { name: STAFF.nurse.name }).check();
  await doctor.getByLabel('Message', { exact: true }).fill(`Is she ready to go home? ${tag}`);
  await doctor.getByRole('button', { name: 'Add a patient' }).click();
  await doctor.getByLabel('Patient name, phone or MRN').fill(patient.fullName.split(' ')[2]);
  await doctor.getByRole('button', { name: 'Find', exact: true }).click();
  await doctor.getByRole('button', { name: patient.fullName }).click();
  await doctor.getByRole('button', { name: 'Send' }).click();
  await expect(doctor.getByText('Sent, not read yet')).toBeVisible();

  // It reaches the nurse's bell without a reload, naming the sender and not the text.
  const bell = nurse.getByRole('button', { name: /^Notifications/ });
  await expect(nurse.getByRole('link', { name: /^Messages, \d+ unread/ })).toBeVisible({ timeout: 30_000 });
  await bell.click();
  const notice = nurse.getByRole('link', { name: new RegExp(`new messages? from ${STAFF.doctor.name}`, 'i') });
  await expect(notice.first()).not.toContainText(tag);
  await notice.first().click();
  await expect(nurse.getByRole('log')).toContainText(tag);
  await expect(nurse.getByRole('log').getByRole('link', { name: `About ${patient.fullName}` })).toBeVisible();
  await nurse.getByLabel('Write a message').fill(`After her last dose ${tag}`);
  await nurse.getByLabel('Write a message').press('Enter');
  await expect(doctor.getByRole('log')).toContainText(`After her last dose ${tag}`);

  // Nobody else reads it, an administrator included.
  const id = new URL(nurse.url()).searchParams.get('c');
  expect((await api('GET', `/api/v1/messages/conversations/${id}/messages`, await login(STAFF.admin.username))).status).toBe(404);

  // The task, from the patient's record.
  await nurse.getByRole('log').getByRole('link', { name: `About ${patient.fullName}` }).click();
  await expect(nurse.getByRole('link', { name: 'Give a task' })).toBeVisible();
  await doctor.getByRole('log').getByRole('link', { name: `About ${patient.fullName}` }).click();
  await doctor.getByRole('link', { name: 'Give a task' }).click();
  await doctor.getByLabel('What needs doing').fill(`Recheck blood pressure ${tag}`);
  await doctor.getByRole('combobox', { name: 'For' }).selectOption('r:NURSE');
  await doctor.getByLabel('Urgent').check();
  await expect(doctor.getByText(`About ${patient.fullName}`)).toBeVisible();
  await doctor.getByRole('button', { name: 'Give task' }).click();
  const given = doctor.getByTestId('task').filter({ hasText: tag });
  await expect(given).toContainText('Any nurse');

  await nurse.getByRole('navigation', { name: 'Modules' }).getByRole('link', { name: 'Tasks' }).click();
  await nurse.getByRole('button', { name: /^For my role/ }).click();
  const task = nurse.getByTestId('task').filter({ hasText: tag });
  await task.getByRole('button', { name: 'Take' }).click();
  await expect(task).toHaveCount(0);
  await nurse.getByRole('button', { name: /^Mine/ }).click();
  await task.getByRole('button', { name: 'Done' }).click();
  await task.getByLabel('Note (optional)').fill('128/82');
  await task.getByRole('button', { name: 'Mark as done' }).click();
  await expect(task).toHaveCount(0);

  await doctor.getByRole('button', { name: 'Finished' }).click();
  await expect(given).toContainText('128/82');
  await given.getByRole('button', { name: 'History' }).click();
  await expect(given.getByRole('listitem')).toHaveText([/gave this to any nurse/, /took it/, /finished it: 128\/82/]);
});
