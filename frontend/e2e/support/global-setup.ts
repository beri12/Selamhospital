import { existsSync, mkdirSync, writeFileSync } from 'node:fs';
import { dirname } from 'node:path';
import { api, clinicToday, eventually, login, ok, ORG, PASS } from './api';
import { PRICES, STAFF, World, WORLD_FILE } from './world';

const BOOTSTRAP_USER = 'e2eadmin';
const DAYS = ['MONDAY', 'TUESDAY', 'WEDNESDAY', 'THURSDAY', 'FRIDAY', 'SATURDAY', 'SUNDAY'];

/**
 * Builds the organisation the workflows run in, through the same APIs an administrator's screens use:
 * two hospitals, a clinic with a doctor's sessions every day, the staff, approved prices, a laboratory test
 * an imaging examination and a stocked medicine. It runs once per fresh stack; a rerun against the same stack reuses what it made.
 */
export default async function globalSetup(): Promise<void> {
  // An empty sign-in is refused by identity itself (4xx) once the gateway and identity both answer.
  await eventually('the gateway and identity', async () => {
    const s = (await api('POST', '/api/v1/auth/login', null, {})).status;
    return s >= 400 && s < 500;
  }, 120);

  if (existsSync(WORLD_FILE) && (await api('POST', '/api/v1/auth/login', null,
      { organizationCode: ORG, username: BOOTSTRAP_USER, password: PASS })).status === 200) {
    return;
  }

  await ok('POST', '/api/v1/auth/password/expired', null, { organizationCode: ORG, username: BOOTSTRAP_USER,
    currentPassword: process.env['E2E_BOOTSTRAP_PASSWORD'] ?? 'temporary pass phrase 4821', newPassword: PASS });
  const root = await login(BOOTSTRAP_USER);

  await ok('PUT', '/api/v1/organization', root, { legalName: 'Selam Health Group PLC', displayName: 'Selam Health',
    countryCode: 'ET', defaultCurrency: 'ETB', timeZone: 'Africa/Addis_Ababa' });
  const bole = (await ok('POST', '/api/v1/facilities', root, { code: 'BOLE', name: 'Selam Bole Hospital', type: 'HOSPITAL' })).id;
  const piassa = (await ok('POST', '/api/v1/facilities', root, { code: 'PIASSA', name: 'Selam Piassa Hospital', type: 'HOSPITAL' })).id;
  await ok('POST', `/api/v1/facilities/${bole}/departments`, root, { code: 'OPD-GEN', name: 'General outpatient', type: 'CLINICAL' });

  for (const person of Object.values(STAFF)) {
    const facility = person === STAFF.piassaReception ? piassa : bole;
    // Identity accepts an assignment only once it has heard of the facility.
    const made = await eventually('identity to know the facility', async () => {
      const r = await api('POST', '/api/v1/users', root, { username: person.username, fullName: person.name,
        roles: [person.role], facilityIds: [facility], primaryFacilityId: facility });
      return r.status === 201 ? r.json!.data : undefined;
    });
    await ok('POST', '/api/v1/auth/password/expired', null, { organizationCode: ORG, username: person.username,
      currentPassword: made.temporaryPassword, newPassword: PASS });
  }

  // The doctor's sessions, all day every day, so the tests can book whatever the hour.
  const admin = await login(STAFF.admin.username);
  const departmentId = await eventually('the appointment service to know the clinic', async () =>
    (await ok<any[]>('GET', '/api/v1/clinics', admin)).find((c) => c.code === 'OPD-GEN')?.id);
  const doctorId = await eventually('the appointment service to know the doctor', async () =>
    (await ok<any[]>('GET', '/api/v1/doctors', admin)).find((d) => d.fullName === STAFF.doctor.name)?.id);
  for (const day of DAYS) {
    await ok('POST', '/api/v1/schedules', admin, { doctorId, departmentId, day, startTime: '00:00', endTime: '23:45',
      slotMinutes: 15, room: 'R4', validFrom: clinicToday(), validTo: null });
  }

  // Prices: one accountant drafts, another approves.
  const maker = await login(STAFF.accountant.username);
  const checker = await login(STAFF.approver.username);
  const services: Record<string, string> = {};
  for (const [code, p] of Object.entries(PRICES)) {
    services[code] = (await ok('POST', '/api/v1/catalogue/services', maker, { code, name: p.name, category: p.category })).id;
    const draft = await ok('POST', '/api/v1/catalogue/tariffs', maker, { serviceId: services[code], facilityId: null,
      payerCategory: 'CASH', amount: p.amount, currency: 'ETB', effectiveFrom: clinicToday(), effectiveTo: null,
      reason: 'Opening price list' });
    await ok('POST', `/api/v1/catalogue/tariffs/${draft.id}/approve`, checker);
  }

  // The laboratory's complete blood count, with the adult haemoglobin ranges.
  const pathologist = await login(STAFF.pathologist.username);
  await ok('POST', '/api/v1/lab/tests', pathologist, { code: 'CBC', name: 'Complete blood count', specimenType: 'EDTA whole blood',
    department: 'Haematology', turnaroundMinutes: 60, active: true, analytes: [{ code: 'HGB', name: 'Haemoglobin',
      resultType: 'NUMERIC', unit: 'g/dL', decimals: 1, ranges: [
        { sex: 'MALE', ageFromYears: 18, ageToYears: null, low: '13.5', high: '17.5', criticalLow: '7', criticalHigh: '20' },
        { sex: 'FEMALE', ageFromYears: 18, ageToYears: null, low: '12.0', high: '15.5', criticalLow: '7', criticalHigh: '20' }] }] });

  // Radiology's CT head, which doctors order from.
  const radiologist = await login(STAFF.radiologist.username);
  await ok('POST', '/api/v1/radiology/procedures', radiologist, { code: 'CT-HEAD', name: 'CT head without contrast', modality: 'CT',
    bodyPart: 'Head', contrast: 'NONE', durationMinutes: 15, preparation: 'Remove metal from the head and neck.', active: true });

  // Amoxicillin in the formulary, and a box of it on the shelf.
  const pharmacist = await login(STAFF.pharmacist.username);
  const medicine = await ok('POST', '/api/v1/pharmacy/medicines', pharmacist, { code: 'AMOX500', genericName: 'Amoxicillin',
    strength: '500 mg', dosageForm: 'CAPSULE', unitOfIssue: 'CAPSULE', drugClass: 'PENICILLIN', controlled: false, active: true });
  const store = await login(STAFF.store.username);
  await eventually('the pharmacy to know the facility', async () => {
    const r = await api('POST', '/api/v1/pharmacy/stock/receipts', store,
      { medicineId: medicine.id, batchNumber: 'AM-2811', expiryDate: '2028-11-30', quantity: 2000 });
    return r.status === 200 || r.status === 201;
  });

  const made: World = { bole, piassa, departmentId, doctorId, services, medicineId: medicine.id };
  mkdirSync(dirname(WORLD_FILE), { recursive: true });
  writeFileSync(WORLD_FILE, JSON.stringify(made, null, 2));
}
