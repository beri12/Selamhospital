import { Browser, expect, Page } from '@playwright/test';
import { ORG, PASS } from './api';

/**
 * One person at their own workstation: a browser context of its own, signed in through the sign-in screen.
 * Several people work the same patient side by side, as they would on separate machines.
 */
export async function signIn(browser: Browser, username: string, init?: () => void): Promise<Page> {
  const context = await browser.newContext();
  if (init) await context.addInitScript(init);
  const page = await context.newPage();
  page.on('pageerror', (e) => console.log(`[${username}] page error: ${e.message}`));
  await page.goto('/sign-in');
  await page.getByLabel('Organisation code', { exact: true }).fill(ORG);
  await page.getByLabel('Username', { exact: true }).fill(username);
  await page.getByLabel('Password', { exact: true }).fill(PASS);
  await page.getByRole('button', { name: 'Sign in' }).click();
  await page.waitForURL((u) => !u.pathname.startsWith('/sign-in'));
  return page;
}

/** Moves within the app without a reload, the way a link does, keeping the tab's sign-in in memory. */
export async function go(page: Page, path: string): Promise<void> {
  await page.evaluate((p) => {
    history.pushState({}, '', p);
    dispatchEvent(new PopStateEvent('popstate'));
  }, path);
  await page.waitForURL((u) => u.pathname + u.search === path || u.pathname === path);
}

/** The row of a table that names this patient. */
export function rowOf(page: Page, patientName: string) {
  return page.locator('tbody tr', { hasText: patientName });
}

export { expect };
