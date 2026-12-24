import { defineConfig } from '@playwright/test';

/**
 * Browser tests of the brief's workflows against the real services.
 *
 * Start the stack first (e2e/stack.sh up); the Angular dev server is started here, proxying /api to the gateway.
 * E2E_BASE_URL points the tests at an app that is already running instead.
 * E2E_CHROMIUM names a Chromium binary when Playwright's own download is not installed.
 */
const baseURL = process.env['E2E_BASE_URL'] ?? 'http://localhost:4300';
const executablePath = process.env['E2E_CHROMIUM'];

export default defineConfig({
  testDir: './e2e',
  globalSetup: './e2e/support/global-setup.ts',
  // The workflows share one cashier counter per cashier and one doctor's board; run them one after another.
  workers: 1,
  fullyParallel: false,
  timeout: 180_000,
  expect: { timeout: 20_000 },
  reporter: [['list']],
  use: {
    baseURL,
    viewport: { width: 1400, height: 1000 },
    trace: 'off',
    screenshot: 'only-on-failure',
    actionTimeout: 20_000,
    launchOptions: executablePath ? { executablePath } : {}
  },
  webServer: process.env['E2E_BASE_URL'] ? undefined : {
    command: 'npx ng serve --port 4300 --proxy-config proxy.conf.json',
    url: baseURL,
    reuseExistingServer: true,
    timeout: 240_000
  }
});
