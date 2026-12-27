import { test } from '@playwright/test';
import { api, consult, eventually, login, ok, registerPatient, unique } from './support/api';
import { expect, go, signIn } from './support/session';
import { STAFF, world } from './support/world';

declare global { interface Window { printedPages?: { css: string; html: string } } }

/** A declined test, a wrong card, two tubes labelled at the bedside, and a rejected specimen asked for again. */
test('identify a patient, collect and label two tubes, and collect a rejected one again', async ({ browser }) => {
  const w = world();
  const desk = await login(STAFF.reception.username);
  const person = (first: string) => registerPatient(desk, w.bole,
    { first, father: 'Alemu', grandfather: unique('Desta'), dateOfBirth: '1975-02-20', sex: 'FEMALE' });
  const [patient, other] = [await person('Meseret'), await person('Birtukan')];
  const card = async (id: string) => (await ok('POST', `/api/v1/patients/${id}/cards`, desk, { reason: 'FIRST' })).masterIdentifier as string;
  const [cardNumber, othersCard] = [await card(patient.id), await card(other.id)];
  const doctorToken = await login(STAFF.doctor.username);
  const zincCode = 'ZN' + Date.now().toString(36).toUpperCase();
  await ok('POST', '/api/v1/lab/tests', await login(STAFF.pathologist.username), { code: zincCode, name: 'Zinc ' + zincCode,
    specimenType: 'Serum', department: 'Biochemistry', turnaroundMinutes: 90, active: true, container: 'Serum separator tube, gold top',
    collectionInstructions: 'Avoid a tight tourniquet and fist clenching.',
    analytes: [{ code: 'ZN', name: 'Zinc', resultType: 'NUMERIC', unit: 'umol/L', decimals: 1, ranges: [] }] });
  const encounter = await consult(desk, doctorToken, w.departmentId, patient.id);
  // The clinical service learns of a new test from the laboratory's events.
  await eventually('the new test can be ordered', async () => {
    const r = await api('POST', `/api/v1/encounters/${encounter.id}/orders/laboratory`, doctorToken,
      { testCodes: ['CBC', zincCode], priority: 'URGENT', clinicalIndication: 'Weakness', instructions: null });
    if (r.status >= 300 && r.json?.error?.code !== 'LAB_TEST_UNKNOWN') throw new Error(`order refused: ${JSON.stringify(r.json)}`);
    return r.status < 300 || undefined;
  });
  await eventually('both orders reach the laboratory', async () =>
    (await ok<any[]>('GET', '/api/v1/lab/orders?encounterId=' + encounter.id, doctorToken)).length === 2 || undefined);

  const nurse = await signIn(browser, STAFF.nurse.username);
  await nurse.addInitScript(() => {
    window.print = () => {
      window.printedPages = { css: document.getElementById('selam-card-page')!.textContent!, html: document.getElementById('print-root')!.innerHTML };
    };
  });
  await nurse.reload();
  await go(nurse, '/laboratory');
  const collect = nurse.getByRole('region', { name: 'Collect', exact: true });

  // She is not ready yet: the reason is kept and the order still waits.
  await nurse.getByRole('button', { name: patient.fullName }).click();
  await collect.locator('select[name=problem]').selectOption('NOT_PREPARED');
  await collect.locator('input[name=problemNote]').fill('Ate at eight');
  await collect.getByRole('button', { name: 'Save reason' }).click();
  await expect(collect).toHaveCount(0);

  // Scanning her card opens her list, and fills the card in; the name is still asked for.
  await nurse.locator('input[name=findCard]').fill(cardNumber);
  await nurse.locator('input[name=findCard]').press('Enter');
  await expect(collect.getByText('Not fasting or not prepared. Ate at eight').first()).toBeVisible();
  await expect(collect.locator('input[name=cardNumber]')).toHaveValue(cardNumber);
  const taken = collect.getByRole('button', { name: '2 specimens collected' });
  await expect(taken).toBeDisabled();
  await collect.locator('input[name=nameConfirmed]').check();

  // Another patient's card stops it.
  await collect.locator('input[name=cardNumber]').fill(othersCard);
  await taken.click();
  await expect(nurse.getByRole('alert')).toContainText('belongs to another patient');
  await collect.locator('input[name=cardNumber]').fill(cardNumber);
  if (process.env['SHOTS']) await nurse.screenshot({ path: process.env['SHOTS'] + '/collect.png', fullPage: true });
  await taken.click();

  await nurse.getByRole('button', { name: 'Print 2 labels' }).click();
  await expect(nurse.getByText('Sent to the printer')).toBeVisible();
  const printed = await nurse.waitForFunction(() => window.printedPages).then((h) => h.jsonValue());
  expect(printed!.css).toContain('50mm 25mm');
  expect(printed!.html.match(/class="specimen-label"/g)).toHaveLength(2);
  expect(printed!.html).toContain(patient.fullName);
  if (process.env['SHOTS']) {
    await nurse.screenshot({ path: process.env['SHOTS'] + '/labels.png', fullPage: true });
    await nurse.evaluate((p) => {
      document.head.insertAdjacentHTML('beforeend', `<style id="t-page">${p!.css}</style>`);
      document.body.insertAdjacentHTML('beforeend', `<div id="print-root">${p!.html}</div>`);
      document.body.classList.add('printing-card');
    }, printed);
    await nurse.pdf({ path: process.env['SHOTS'] + '/labels.pdf', preferCSSPageSize: true });
    await nurse.reload();
  }

  // The laboratory finds one haemolysed and rejects it; the ward sees why it is wanted again, and so does the doctor.
  const orders = await ok<any[]>('GET', '/api/v1/lab/orders?encounterId=' + encounter.id, doctorToken);
  const zinc = orders.find((o) => o.testCode === zincCode);
  const tech = await signIn(browser, STAFF.labTech.username);
  await tech.getByRole('tab', { name: 'To receive' }).click();
  await tech.locator('select[name=condition]').selectOption('HAEMOLYSED');
  await tech.locator('input[name=barcode]').fill(zinc.samples[0].barcode);
  await tech.locator('input[name=barcode]').press('Enter');
  await expect(tech.getByText('Identity checked by name and card, with the patient')).toBeVisible();
  await expect(tech.locator('select[name=condition]')).toHaveValue('GOOD');
  if (process.env['SHOTS']) await tech.screenshot({ path: process.env['SHOTS'] + '/receive.png', fullPage: true });
  await tech.locator('input[name=rejectReason]').fill('Haemolysed');
  await tech.getByRole('button', { name: 'Reject', exact: true }).click();
  await expect(tech.getByText('rejected: Haemolysed')).toBeVisible();

  if (process.env['SHOTS']) await go(nurse, '/laboratory');
  await nurse.getByRole('button', { name: 'Refresh' }).click();
  await expect(nurse.getByRole('button', { name: patient.fullName })).toContainText('Collect again');
  const doctor = await signIn(browser, STAFF.doctor.username);
  await go(doctor, '/consultation/' + encounter.id);
  await expect(doctor.getByText('will be collected again: Haemolysed')).toBeVisible();
});
