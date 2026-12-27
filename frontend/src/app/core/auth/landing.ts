/** The screen each role works on, which the dashboard's first button opens. The first match wins. */
const LANDING: Array<[string[], string]> = [
  [['RECEPTIONIST', 'HOSPITAL_ADMIN', 'BRANCH_ADMIN', 'ORG_ADMIN', 'SUPER_ADMIN'], '/reception'],
  [['DOCTOR', 'NURSE'], '/queue'],
  [['LAB_TECHNICIAN', 'PATHOLOGIST'], '/laboratory'],
  [['RADIOGRAPHER', 'RADIOLOGIST'], '/radiology'],
  [['PHARMACIST'], '/pharmacy'],
  [['INVENTORY_OFFICER'], '/pharmacy/stock'],
  [['CASHIER'], '/billing'],
  [['ACCOUNTANT'], '/catalogue']
];

export const DASHBOARD = '/home';

export function landingFor(roles: string[]): string {
  for (const [match, path] of LANDING) {
    if (match.some((r) => roles.includes(r))) return path;
  }
  return '/home';
}
