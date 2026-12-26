import { execFileSync } from 'node:child_process';
import { connect } from 'node:net';
import { join } from 'node:path';
import { test } from '@playwright/test';
import { api, consult, eventually, login, ok, registerPatient, unique } from './support/api';
import { expect, go, signIn } from './support/session';
import { STAFF, world } from './support/world';

const SIMULATOR = join(__dirname, '..', '..', 'tools', 'analyser-simulator', 'simulate.py');
const PYTHON = process.env['E2E_SIMULATOR_PYTHON'] ?? 'python3';
// e2e/stack.sh opens these ports; selam-local.ps1 -Analysers opens 2575 and 6000.
const HL7_PORT = process.env['E2E_ANALYSER_HL7_PORT'] ?? '52575';
const ASTM_PORT = process.env['E2E_ANALYSER_ASTM_PORT'] ?? '56000';

/** Sends one specimen as the analyser would, and says whether it was kept. */
function send(protocol: 'hl7' | 'astm', sender: string, barcode: string, result: string): boolean {
  try {
    execFileSync(PYTHON, [SIMULATOR, '--protocol', protocol, '--port', protocol === 'hl7' ? HL7_PORT : ASTM_PORT,
      '--sender', sender, '--barcode', barcode, '--result', result], { encoding: 'utf8' });
    return true;
  } catch (e) {
    if ((e as { status?: number }).status === 3) return false;
    throw e;
  }
}

function listening(port: string): Promise<boolean> {
  return new Promise((resolve) => {
    const socket = connect(Number(port), 'localhost');
    socket.once('connect', () => { socket.destroy(); resolve(true); });
    socket.once('error', () => resolve(false));
  });
}

/**
 * Analysers: the pathologist registers one on the screen; it reads the specimen's barcode and sends results
 * over HL7, then ASTM; a value that cannot be used is explained, a good one is accepted by the technician,
 * and it is verified and released as its own. The analyser is simulated: this proves Selam's side only.
 */
test('register an analyser, receive its results, accept, verify and release them', async ({ browser }) => {
  test.skip(!(await listening(HL7_PORT)) || !(await listening(ASTM_PORT)),
    'The laboratory service is not listening for analysers: run e2e/stack.sh, or selam-local.ps1 up -Analysers and set the ports.');
  const w = world();
  const sender = unique('SIM');
  const patient = await registerPatient(await login(STAFF.reception.username), w.bole,
    { first: 'Hiwot', father: 'Getachew', grandfather: unique('Lemma'), dateOfBirth: '1990-03-08', sex: 'FEMALE' });
  const doctorToken = await login(STAFF.doctor.username);
  const encounter = await consult(await login(STAFF.reception.username), doctorToken, w.departmentId, patient.id);
  await ok('POST', `/api/v1/encounters/${encounter.id}/orders`, doctorToken,
    { orderType: 'LABORATORY', itemCode: 'CBC', itemName: 'Complete blood count', priority: 'ROUTINE', instructions: null });
  const order = await eventually('the order reaches the laboratory', async () =>
    (await api('GET', '/api/v1/lab/orders?encounterId=' + encounter.id, doctorToken)).json!.data[0]);
  const collected = await ok('POST', `/api/v1/lab/orders/${order.id}/collect`, await login(STAFF.nurse.username), {});
  const barcode = collected.samples[0].barcode;
  await ok('POST', '/api/v1/lab/specimens/receive', await login(STAFF.labTech.username), { barcode });

  // Nobody has registered it yet, so it is refused.
  expect(send('hl7', sender, barcode, 'HGB=11.2:g/dL')).toBe(false);

  const pathologist = await signIn(browser, STAFF.pathologist.username);
  await go(pathologist, '/laboratory');
  await pathologist.getByRole('link', { name: 'Analysers' }).click();
  for (const protocol of ['HL7 v2', 'ASTM']) {
    const form = pathologist.getByRole('form', { name: 'Analyser' });
    await form.locator('input[name=name]').fill(`Simulated ${protocol} ${sender}`);
    await form.locator('select[name=protocol]').selectOption({ label: protocol });
    await form.locator('input[name=sender]').fill(sender);
    await form.getByRole('button', { name: 'Add a code' }).click();
    await form.locator('input[name=c-code-0]').fill('HGB');
    await form.locator('select[name=c-test-0]').selectOption({ label: 'Complete blood count' });
    await expect(form.locator('select[name=c-analyte-0]')).toHaveValue('HGB');
    await form.getByRole('button', { name: 'Add analyser' }).click();
    await expect(pathologist.getByText(`Simulated ${protocol} ${sender} saved.`)).toBeVisible();
  }

  // The first reading is beyond the instrument's range; it is kept, and not turned into a number.
  expect(send('hl7', sender, barcode, 'HGB=>25:g/dL')).toBe(true);
  const tech = await signIn(browser, STAFF.labTech.username);
  await tech.getByRole('tab', { name: 'To enter' }).click();
  const row = tech.getByRole('row').filter({ hasText: patient.fullName });
  await expect(row.getByText('Analyser results waiting')).toBeVisible();
  await tech.getByRole('button', { name: patient.fullName }).click();
  await expect(tech.getByText(/which is not a plain number/)).toBeVisible();
  await expect(tech.locator('input[name=v-HGB]')).toHaveValue('');
  await expect(tech.getByRole('button', { name: 'Save results' })).toBeDisabled();

  // Run again, this time over ASTM: the technician checks, and accepts.
  expect(send('astm', sender, barcode, 'HGB=11.24:g/dL')).toBe(true);
  await tech.getByRole('button', { name: 'Check the analysers again' }).click();
  await expect(tech.locator('input[name=v-HGB]')).toHaveValue('11.2');
  await expect(tech.getByText(/sent as 11.24/)).toBeVisible();
  await tech.screenshot({ path: join(__dirname, '.stack', 'lab-analyser.png') });
  await tech.getByRole('button', { name: 'Save results' }).click();
  await expect(tech.getByText(`Accepted by ${STAFF.labTech.name}`)).toBeVisible();
  await expect(tech.getByText('Low', { exact: true }).first()).toBeVisible();
  // Accepting is not releasing.
  const early = await api('GET', '/api/v1/lab/orders?encounterId=' + encounter.id, doctorToken);
  expect(early.json!.data[0].results).toHaveLength(0);

  // A barcode nobody issued is kept where the laboratory will see it.
  expect(send('hl7', sender, 'LOST-' + sender, 'HGB=9.9:g/dL')).toBe(true);
  await pathologist.reload();
  const messages = pathologist.getByRole('region', { name: 'Messages' });
  await expect(messages.getByRole('listitem').filter({ hasText: 'LOST-' + sender })).toContainText('No specimen here has that barcode');
  await pathologist.screenshot({ path: join(__dirname, '.stack', 'lab-analysers.png'), fullPage: true });

  await go(pathologist, '/laboratory');
  await pathologist.getByRole('tab', { name: 'To verify' }).click();
  await pathologist.getByRole('button', { name: patient.fullName }).click();
  await pathologist.getByRole('button', { name: 'Verify and release' }).click();
  await expect(pathologist.getByText(`Verified by ${STAFF.pathologist.name}`)).toBeVisible();
  const released = await api('GET', '/api/v1/lab/orders?encounterId=' + encounter.id, doctorToken);
  expect(released.json!.data[0].results[0]).toMatchObject({ numericValue: 11.2, flag: 'LOW', source: 'ANALYSER' });
});
