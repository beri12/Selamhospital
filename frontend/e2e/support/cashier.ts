import { expect, Locator, Page } from '@playwright/test';
import { api, login } from './api';

/**
 * Closes a shift a failed earlier run left open at this cashier's counter, so the test starts at an empty
 * counter. Counted at the expected amount, with a note saying why; a real counter never does this.
 */
export async function clearCounter(username: string): Promise<void> {
  const token = await login(username);
  const current = await api('GET', '/api/v1/billing/shifts/current', token);
  const shift = current.status === 200 ? current.json?.data : null;
  if (shift?.id) {
    await api('POST', `/api/v1/billing/shifts/${shift.id}/close`, token,
      { countedCash: shift.expectedCash, note: 'Left open by an interrupted test run' });
  }
}

export async function openShift(page: Page, float: string): Promise<void> {
  await page.getByLabel('Opening float').fill(float);
  await page.getByRole('button', { name: 'Open shift' }).click();
  await expect(page.getByText(`The drawer should hold ${Number(float).toFixed(2)}`)).toBeVisible();
}

/**
 * Opens the patient's invoice from a tab of the cashier's list. Charges arrive from the clinical services by
 * Kafka, so the list is reopened until the invoice shows.
 */
export async function openInvoice(page: Page, tab: 'Not issued' | 'To pay' | 'Paid', patientName: string): Promise<Locator> {
  const other = tab === 'Not issued' ? 'To pay' : 'Not issued';
  const entry = page.getByRole('button', { name: patientName });
  await expect(async () => {
    await page.getByRole('tab', { name: other }).click();
    await page.getByRole('tab', { name: tab }).click();
    await expect(entry).toBeVisible({ timeout: 2_000 });
  }).toPass({ timeout: 45_000 });
  await entry.click();
  return page.getByRole('region', { name: 'Invoice' });
}

/** Waits for the invoice to hold this many lines, reopening it as charges arrive. */
export async function waitForLines(page: Page, tab: 'Not issued', patientName: string, lines: number): Promise<Locator> {
  let invoice!: Locator;
  await expect(async () => {
    invoice = await openInvoice(page, tab, patientName);
    await expect(invoice.locator('tbody tr')).toHaveCount(lines, { timeout: 2_000 });
  }).toPass({ timeout: 45_000 });
  return invoice;
}
