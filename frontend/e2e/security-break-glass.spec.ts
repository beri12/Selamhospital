import { test } from '@playwright/test';
import { api, login, registerPatient, unique } from './support/api';
import { expect, go, signIn } from './support/session';
import { STAFF, world } from './support/world';

/**
 * The third access check (docs/security.md): a doctor outside the patient's
 * care team must break glass, with a reason; a medical director reviews it.
 */
test('a doctor outside the care team breaks glass with a reason, and the medical director reviews it', async ({ browser }) => {
  const w = world();
  // Registered, but not attending: no ticket, no consultation, nobody caring for them yet.
  const patient = await registerPatient(await login(STAFF.reception.username), w.bole,
    { first: 'Tigist', father: 'Alemayehu', grandfather: unique('Wolde'), dateOfBirth: '1968-02-11', sex: 'FEMALE' });

  const eden = await signIn(browser, STAFF.otherDoctor.username);
  await go(eden, `/consultation?patient=${patient.id}`);
  const prompt = eden.getByRole('region', { name: 'Emergency access' });
  await expect(prompt).toContainText("You are not in this patient's care team here");
  const open = prompt.getByRole('button', { name: 'Open in an emergency' });
  await prompt.getByLabel('Why do you need the record now?').fill('urgent');
  await expect(open, 'a reason of a word is not enough').toBeDisabled();
  const reason = `Collapsed in the waiting area, no relative present, need her history (${unique('run')})`;
  await prompt.getByLabel('Why do you need the record now?').fill(reason);
  await open.click();
  await expect(eden.getByRole('alert').filter({ hasText: 'Emergency access until' }))
    .toContainText('Every view is recorded');
  await expect(eden.getByText(patient.fullName)).toBeVisible();
  await expect(eden).toHaveURL(/\/consultation\/[0-9a-f-]{36}/);

  // A doctor cannot see or review the queue of emergency accesses.
  const edenToken = await login(STAFF.otherDoctor.username);
  expect((await api('GET', '/api/v1/care-access/break-glass', edenToken)).status).toBe(403);

  const director = await signIn(browser, STAFF.director.username);
  await director.getByRole('navigation', { name: 'Modules' }).getByRole('link', { name: 'Emergency access reviews' }).click();
  const item = director.getByRole('listitem').filter({ hasText: reason });
  await expect(item).toContainText(STAFF.otherDoctor.name);
  await expect(item).toContainText(`opened ${patient.fullName}'s record`);
  await expect(item.getByRole('button', { name: 'Not appropriate' }), 'needs a note').toBeDisabled();
  await item.getByLabel('Review note').fill('Patient collapsed; access was needed');
  await item.getByRole('button', { name: 'Appropriate', exact: true }).click();
  await expect(director.getByRole('listitem').filter({ hasText: reason })).toHaveCount(0);
  await director.getByLabel('Include reviewed').check();
  await expect(director.getByRole('listitem').filter({ hasText: reason }))
    .toContainText(`Appropriate, reviewed by ${STAFF.director.name}`);
});
