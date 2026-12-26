import { execFileSync } from 'node:child_process';
import { join } from 'node:path';
import { test } from '@playwright/test';
import { api, consult, login, registerPatient, unique } from './support/api';
import { expect, go, signIn } from './support/session';
import { STAFF, world } from './support/world';

const SIMULATOR = join(__dirname, '..', '..', 'tools', 'modality-simulator', 'simulate.py');
const PYTHON = process.env['E2E_SIMULATOR_PYTHON'] ?? 'python3';
const ORTHANC_PASSWORD = process.env['ORTHANC_PASSWORD'] ?? 'e2e orthanc 2027';
// e2e/stack.sh puts Orthanc's DICOM port on 54242; selam-local.ps1 -Pacs on 4242.
const DICOM_PORT = process.env['E2E_PACS_DICOM_PORT'] ?? '54242';

/** The branch's date and a time a few minutes ahead, as its clocks show them. */
function branchSoon(): { date: string; time: string } {
  const at = new Date(Date.now() + 10 * 60_000);
  const zone = 'Africa/Addis_Ababa';
  const date = new Intl.DateTimeFormat('en-CA', { timeZone: zone, year: 'numeric', month: '2-digit', day: '2-digit' }).format(at);
  const time = new Intl.DateTimeFormat('en-GB', { timeZone: zone, hour: '2-digit', minute: '2-digit', hourCycle: 'h23' }).format(at);
  return { date, time };
}

/**
 * Imaging: the doctor orders a CT with a clinical question; the radiographer books it, which puts it on the
 * PACS's modality worklist; the simulated scanner reads that worklist and sends its images; completing the
 * scan links the study by accession number; the radiologist opens it in OHIF, reports and signs; the doctor
 * reads the signed report. The scanner is simulated: this proves Selam's side, not any real scanner.
 */
test('order, book, scan through the worklist, report in the viewer, and read the report', async ({ browser }) => {
  const w = world();
  const patient = await registerPatient(await login(STAFF.reception.username), w.bole,
    { first: 'Almaz', father: 'Tadesse', grandfather: unique('Wolde'), dateOfBirth: '1975-06-14', sex: 'FEMALE' });
  const doctorToken = await login(STAFF.doctor.username);
  const encounter = await consult(await login(STAFF.reception.username), doctorToken, w.departmentId, patient.id);

  // The doctor orders from radiology's list, with the question the report must answer.
  const doctor = await signIn(browser, STAFF.doctor.username);
  await go(doctor, '/consultation/' + encounter.id);
  const panel = doctor.getByRole('region', { name: 'Imaging' });
  await doctor.locator('select[name=imagingProcedure]').selectOption({ label: 'CT head without contrast (CT)' });
  await expect(panel.getByText('Preparation: Remove metal from the head and neck.')).toBeVisible();
  await doctor.locator('select[name=imagingPriority]').selectOption('URGENT');
  await doctor.locator('input[name=imagingQuestion]').fill('Sudden severe headache; exclude haemorrhage');
  await panel.getByRole('button', { name: 'Order examination' }).click();
  await expect(panel.getByText('Requested, not yet booked')).toBeVisible({ timeout: 30_000 });
  const ordered = await api('GET', '/api/v1/radiology/exams?encounterId=' + encounter.id, doctorToken);
  test.skip(!ordered.json!.data[0].pacsConnected,
    'No PACS is connected to the radiology service: run the stack with Orthanc (e2e/stack.sh, or selam-local.ps1 up -Pacs).');

  // The radiographer books it on the CT scanner; it goes onto the PACS's worklist.
  const radiographer = await signIn(browser, STAFF.radiographer.username);
  await expect(radiographer).toHaveURL(/\/radiology$/);
  await radiographer.getByRole('button', { name: patient.fullName }).click();
  const exam = radiographer.getByRole('region', { name: 'Exam' });
  await expect(exam.getByText('Sudden severe headache; exclude haemorrhage')).toBeVisible();
  const soon = branchSoon();
  await radiographer.locator('input[name=bookDate]').fill(soon.date);
  await radiographer.locator('input[name=bookTime]').fill(soon.time);
  await radiographer.locator('input[name=room]').fill('CT room 1');
  await radiographer.locator('input[name=stationAet]').fill('SIMCT');
  await exam.getByRole('button', { name: 'Book', exact: true }).click();
  await expect(exam.getByText(/On the scanners' worklist under record number/)).toBeVisible();
  const accession = (await exam.locator('dd.font-mono').innerText()).trim();
  expect(accession).toMatch(/^BOLE\d{8}$/);

  // The scanner finds the exam in its worklist, by the accession number.
  const listed = execFileSync(PYTHON, [SIMULATOR, '--port', DICOM_PORT, '--list'], { encoding: 'utf8' });
  expect(listed).toContain(accession);

  // Arrival needs the identity check; then the scan.
  await expect(exam.getByRole('button', { name: 'Mark as arrived' })).toBeDisabled();
  await exam.getByLabel("I have checked the patient's identity against the record").check();
  await exam.getByRole('button', { name: 'Mark as arrived' }).click();
  await exam.getByRole('button', { name: 'Start the scan' }).click();
  execFileSync(PYTHON, [SIMULATOR, '--port', DICOM_PORT, '--accession', accession, '--images', '6'], { encoding: 'utf8' });
  await exam.getByRole('button', { name: 'Scan completed' }).click();
  await expect(exam.getByText('1 series, 6 images in the PACS.')).toBeVisible();

  // The radiologist opens the study in OHIF, writes the report and signs it.
  const radiologist = await signIn(browser, STAFF.radiologist.username);
  await expect(radiologist).toHaveURL(/\/radiology$/);
  await radiologist.getByRole('button', { name: patient.fullName }).click();
  const reading = radiologist.getByRole('region', { name: 'Exam' });
  const viewerUrl = await reading.getByRole('link', { name: 'Open the images in the viewer' }).getAttribute('href');
  expect(viewerUrl).toMatch(/\/ohif\/viewer\?StudyInstanceUIDs=[\d.]+$/);
  const pacs = await browser.newContext({ httpCredentials: { username: 'selam', password: ORTHANC_PASSWORD } });
  const viewer = await pacs.newPage();
  await viewer.goto(viewerUrl!);
  await expect(viewer.locator('canvas').first()).toBeVisible({ timeout: 60_000 });
  await viewer.waitForTimeout(3000);
  await viewer.screenshot({ path: join(__dirname, '.stack', 'ohif-viewer.png') });
  await pacs.close();

  await expect(reading.getByRole('button', { name: 'Sign the report' })).toBeDisabled();
  await radiologist.locator('textarea[name=findings]').fill('No intracranial haemorrhage. Ventricles normal in size.');
  await radiologist.locator('textarea[name=impression]').fill('No acute intracranial abnormality.');
  await reading.getByRole('button', { name: 'Save draft' }).click();
  await expect(reading.getByText(/Draft saved/)).toBeVisible();
  // The doctor does not see a draft.
  const early = await api('GET', '/api/v1/radiology/exams?encounterId=' + encounter.id, doctorToken);
  expect(early.json!.data[0].reports).toHaveLength(0);
  await reading.getByRole('button', { name: 'Sign the report' }).click();
  await expect(reading.getByText(`Report, signed by ${STAFF.radiologist.name}`)).toBeVisible();
  await radiologist.screenshot({ path: join(__dirname, '.stack', 'radiology-report.png') });

  // The doctor reads the signed report in the consultation.
  await go(doctor, '/queue');
  await go(doctor, '/consultation/' + encounter.id);
  await expect(panel.getByText('No acute intracranial abnormality.')).toBeVisible();
  await panel.getByRole('button', { name: 'I have read this report' }).click();
  await expect(panel.getByText(`Read by ${STAFF.doctor.name}`)).toBeVisible();
});
