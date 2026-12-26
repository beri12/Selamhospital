import { existsSync, readFileSync } from 'node:fs';
import { join } from 'node:path';

/** What the global set-up made, written once per fresh stack and read by every spec. */
export interface World {
  bole: string;
  piassa: string;
  departmentId: string;
  doctorId: string;
  services: Record<string, string>;
  medicineId: string;
}

export const WORLD_FILE = join(__dirname, '..', '.stack', 'world.json');

export function world(): World {
  if (!existsSync(WORLD_FILE)) throw new Error('no ' + WORLD_FILE + ': the global set-up did not run');
  return JSON.parse(readFileSync(WORLD_FILE, 'utf8')) as World;
}

/** The staff the set-up creates, all at Selam Bole Hospital except the Piassa receptionist. */
export const STAFF = {
  admin: { username: 'hana.admin', name: 'Hana Girma', role: 'HOSPITAL_ADMIN' },
  reception: { username: 'abeba.reception', name: 'Abeba Tesfaye', role: 'RECEPTIONIST' },
  piassaReception: { username: 'mulu.reception', name: 'Mulu Bekele', role: 'RECEPTIONIST' },
  doctor: { username: 'dawit.doctor', name: 'Dr Dawit Haile', role: 'DOCTOR' },
  nurse: { username: 'selam.nurse', name: 'Selamawit Kebede', role: 'NURSE' },
  labTech: { username: 'kebede.lab', name: 'Kebede Alemu', role: 'LAB_TECHNICIAN' },
  pathologist: { username: 'lemlem.path', name: 'Dr Lemlem Haile', role: 'PATHOLOGIST' },
  radiographer: { username: 'bereket.rad', name: 'Bereket Tadesse', role: 'RADIOGRAPHER' },
  radiologist: { username: 'meron.radiol', name: 'Dr Meron Assefa', role: 'RADIOLOGIST' },
  pharmacist: { username: 'hirut.pharm', name: 'Hirut Tesfaye', role: 'PHARMACIST' },
  store: { username: 'kebede.store', name: 'Kebede Tadesse', role: 'INVENTORY_OFFICER' },
  cashier: { username: 'tigist.cash', name: 'Tigist Alemu', role: 'CASHIER' },
  cashier2: { username: 'ruth.cash', name: 'Ruth Mengistu', role: 'CASHIER' },
  cashier3: { username: 'samuel.cash', name: 'Samuel Tefera', role: 'CASHIER' },
  accountant: { username: 'yonas.acct', name: 'Yonas Haile', role: 'ACCOUNTANT' },
  approver: { username: 'saba.acct', name: 'Saba Girma', role: 'ACCOUNTANT' },
  otherDoctor: { username: 'eden.doctor', name: 'Dr Eden Bekele', role: 'DOCTOR' },
  director: { username: 'meseret.md', name: 'Dr Meseret Alemu', role: 'MEDICAL_DIRECTOR' }
} as const;

/** Approved cash prices, in birr. */
export const PRICES = {
  'CONSULT-GP': { name: 'General consultation', category: 'CONSULTATION', amount: '150.00' },
  CBC: { name: 'Complete blood count', category: 'LABORATORY', amount: '150.00' },
  AMOX500: { name: 'Amoxicillin 500 mg capsule', category: 'PHARMACY_FEE', amount: '12.50' }
} as const;
