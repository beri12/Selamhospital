import { test } from '@playwright/test';
import { unique } from './support/api';
import { expect, go, rowOf, signIn } from './support/session';
import { STAFF } from './support/world';

/**
 * Brief workflow 1: register patient → generate MRN → print barcode card → scan patient → create visit.
 * Also brief workflow 19 for the card: another branch recognises the card but does not open the record.
 */
test('register, print the card, scan it, and open a visit', async ({ browser }) => {
  const grandfather = unique('Tadesse');
  const fullName = `Meseret Alemu ${grandfather}`;

  // The print dialog is replaced by a recorder, so the test can read what would have gone to the printer.
  const desk = await signIn(browser, STAFF.reception.username, () => {
    const w = window as unknown as { __prints: { cards: number; text: string | null }[]; print: () => void };
    w.__prints = [];
    w.print = () => w.__prints.push({
      cards: document.querySelectorAll('#print-root [data-testid=patient-card]').length,
      text: (document.querySelector('#print-root [data-testid=patient-card]') as HTMLElement | null)?.innerText ?? null
    });
  });
  await expect(desk).toHaveURL(/\/reception$/);

  // Register.
  await desk.getByLabel('Given name', { exact: true }).fill('Meseret');
  await desk.getByLabel('Father name', { exact: true }).fill('Alemu');
  await desk.getByLabel('Grandfather name', { exact: true }).fill(grandfather);
  await desk.getByLabel('Date of birth').fill('1988-03-14');
  await desk.getByLabel('Mobile').fill('0911' + String(Math.floor(Math.random() * 1e6)).padStart(6, '0'));
  await desk.getByRole('button', { name: 'Register patient' }).click();
  await desk.getByRole('link', { name: 'Open record and print card' }).click();
  await expect(desk).toHaveURL(/\/patients\/[0-9a-f-]{36}$/);
  const recordPath = new URL(desk.url()).pathname;
  await expect(desk.getByTestId('patient-name')).toHaveText(fullName);

  // Print the first card: one card, carrying the master identifier and the facility's MRN.
  await expect(desk.getByText('No card has been printed')).toBeVisible();
  await desk.getByRole('button', { name: 'Print first card' }).click();
  await expect.poll(() => desk.evaluate(() => (window as any).__prints.length)).toBe(1);
  const printed = (await desk.evaluate(() => (window as any).__prints[0])) as { cards: number; text: string };
  expect(printed.cards).toBe(1);
  const masterId = printed.text.match(/SLM-[0-9A-Z]{4}-[0-9A-Z]{4}-[0-9A-Z]/)?.[0];
  const mrn = printed.text.match(/BOLE-\d{6}/)?.[0];
  expect(masterId, 'master identifier on the card').toBeTruthy();
  expect(mrn, 'Bole MRN on the card').toBeTruthy();
  expect(printed.text).toContain(fullName);
  await expect(desk.getByTestId('card-history').getByText('Card 1')).toBeVisible();

  // Scan the card at the desk: the scanner types the number and Enter.
  await go(desk, '/reception');
  const scan = desk.getByLabel('Scan or type a card number');
  await scan.fill(masterId!);
  await scan.press('Enter');
  await expect(desk).toHaveURL(new RegExp(recordPath + '$'));
  await expect(desk.getByTestId('patient-name')).toHaveText(fullName);

  // A misread digit fails the check character and opens nothing.
  const misread = masterId!.slice(0, 5) + (masterId![5] === '7' ? '8' : '7') + masterId!.slice(6);
  await scan.fill(misread);
  await scan.press('Enter');
  await expect(desk.getByRole('alert').filter({ hasText: 'card number' })).toBeVisible();
  await expect(desk).toHaveURL(new RegExp(recordPath + '$'));

  // Create the visit: the patient joins the clinic queue and gets a ticket.
  await desk.getByRole('navigation', { name: 'Modules' }).getByRole('link', { name: 'Queue' }).click();
  await desk.getByLabel('Add a walk-in: name, phone or MRN').fill(mrn!);
  await desk.getByRole('button', { name: 'Find' }).click();
  await desk.getByRole('button', { name: 'Add to queue' }).click();
  const row = rowOf(desk, fullName);
  await expect(row).toBeVisible();
  await expect(row).toContainText('Walk-in');
  await expect(row).toContainText(/OPDGEN-\d{3}/);
  // Leave the queue as it was found: the patient leaves without being seen.
  await row.getByRole('button', { name: 'Left' }).click();
  await expect(row).toHaveCount(0);

  // At Piassa the same card is recognised as a Selam card, but the Bole record does not open.
  const piassa = await signIn(browser, STAFF.piassaReception.username);
  const otherScan = piassa.getByLabel('Scan or type a card number');
  await otherScan.fill(masterId!);
  await otherScan.press('Enter');
  await expect(piassa.getByRole('alert').filter({ hasText: 'branch' })).toBeVisible();
  await expect(piassa).toHaveURL(/\/reception$/);
});
