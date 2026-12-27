/**
 * The workstation's modules. A module appears when the user holds one of its roles
 * or one of its permissions; the services enforce the same rules on every call.
 */
export interface NavItem {
  path: string;
  label: string;
  /** One line for the home page: what the module is for. */
  description: string;
  icon: IconName;
  roles?: string[];
  permissions?: string[];
  /** Shown to everyone who is signed in. */
  everyone?: boolean;
  /** Modules of one group fold together in the sidebar. */
  group?: string;
}

export type IconName =
  'home' | 'users' | 'calendar' | 'queue' | 'flask' | 'scan' | 'pill' | 'box' | 'bed' | 'heart' | 'wallet'
  | 'building' | 'clock' | 'tag' | 'shield' | 'file' | 'user-plus' | 'settings' | 'search' | 'plus' | 'bell' | 'menu'
  | 'panel' | 'chevron-down' | 'chevron-left' | 'chevron-right' | 'arrow-right' | 'alert' | 'check' | 'logout' | 'pin'
  | 'message' | 'tasks' | 'phone' | 'user' | 'close' | 'target';

export const NAV: NavItem[] = [
  { path: '/home', label: 'Dashboard', description: 'Your day and your work', icon: 'home', everyone: true },
  { path: '/messages', label: 'Messages', description: 'Write to colleagues', icon: 'message', everyone: true },
  { path: '/tasks', label: 'Tasks', description: 'Work given to you, your role or by you', icon: 'tasks', everyone: true },
  { path: '/patients', label: 'Patients', description: 'Find a patient and open the record', icon: 'users',
    permissions: ['patient.read'] },
  { path: '/reception', label: 'Registration', description: 'Register a new patient', icon: 'user-plus',
    roles: ['RECEPTIONIST', 'HOSPITAL_ADMIN', 'BRANCH_ADMIN', 'ORG_ADMIN', 'SUPER_ADMIN'] },
  { path: '/appointments', label: 'Appointments', description: 'Book and manage clinic appointments', icon: 'calendar',
    permissions: ['appointment.manage', 'queue.manage'] },
  { path: '/queue', label: 'Queue', description: 'Patients waiting, called and in consultation', icon: 'queue',
    permissions: ['queue.manage', 'queue.call', 'triage.record'] },
  { path: '/consultations', label: 'Consultations', description: 'Your notes, signed and still to sign', icon: 'file',
    permissions: ['encounter.sign'] },
  { path: '/treatment-plans', label: 'Treatment plans', description: 'Plans you lead and their reviews', icon: 'target',
    permissions: ['encounter.sign'] },
  { path: '/laboratory', label: 'Laboratory', description: 'Collect, result and verify tests', icon: 'flask',
    permissions: ['lab.collect', 'lab.process', 'lab.verify'] },
  { path: '/laboratory/examinations', label: 'Laboratory tests', description: 'What each test needs and how long it takes',
    icon: 'search', permissions: ['order.place', 'encounter.document', 'lab.process', 'lab.verify', 'lab.catalogue.manage'] },
  { path: '/radiology', label: 'Radiology', description: 'Book, scan and report imaging', icon: 'scan',
    permissions: ['imaging.perform', 'imaging.report'], group: 'Imaging' },
  { path: '/radiology/procedures', label: 'Imaging examinations', description: 'The examinations doctors can order',
    icon: 'tag', permissions: ['imaging.catalogue.manage'], group: 'Imaging' },
  { path: '/pharmacy', label: 'Prescriptions', description: 'Verify and dispense prescriptions', icon: 'pill',
    permissions: ['pharmacy.dispense'], group: 'Pharmacy' },
  { path: '/pharmacy/stock', label: 'Pharmacy stock', description: 'Receive and count medicines', icon: 'box',
    permissions: ['stock.manage'], group: 'Pharmacy' },
  { path: '/pharmacy/medicines', label: 'Medicines', description: 'The formulary doctors prescribe from', icon: 'tag',
    permissions: ['formulary.manage'], group: 'Pharmacy' },
  { path: '/wards', label: 'Wards and beds', description: 'Admissions, beds and transfers', icon: 'bed',
    permissions: ['admission.manage', 'admission.request', 'ward.manage'], group: 'Inpatients' },
  { path: '/nursing', label: 'Nursing station', description: 'Observations and medicines on the ward', icon: 'heart',
    permissions: ['medication.administer'], group: 'Inpatients' },
  { path: '/billing', label: 'Billing & invoices', description: 'Invoices, payments and the cash drawer', icon: 'wallet',
    permissions: ['billing.collect', 'billing.invoice'], group: 'Finance' },
  { path: '/catalogue', label: 'Services and prices', description: 'Price lists and their approval', icon: 'tag',
    permissions: ['tariff.manage', 'billing.approve'], group: 'Finance' },
  { path: '/organisation', label: 'Organisation', description: 'Branches, departments and rooms', icon: 'building',
    permissions: ['facility.manage'], group: 'Administration' },
  { path: '/staff', label: 'Staff', description: 'Who works here, their roles and branches', icon: 'user',
    permissions: ['user.read'], group: 'Administration' },
  { path: '/clinic-sessions', label: 'Clinic sessions', description: "Doctors' weekly sessions", icon: 'clock',
    permissions: ['schedule.manage'], group: 'Administration' },
  { path: '/access-reviews', label: 'Emergency access reviews', description: 'Review break-glass access', icon: 'shield',
    permissions: ['access.review'], group: 'Administration' },
  { path: '/account/authenticator', label: 'Account security', description: 'Your authenticator app', icon: 'settings',
    everyone: true }
];

/** Paths that have other modules below them, so they are active only on an exact match. */
export const EXACT = ['/pharmacy', '/radiology', '/laboratory'];

/** Whether the person holds one of the module's roles or permissions. */
export function opens(item: NavItem, auth: { hasRole(...r: string[]): boolean; hasPermission(p: string): boolean }): boolean {
  return !!item.everyone || (item.roles ?? []).some((r) => auth.hasRole(r))
    || (item.permissions ?? []).some((p) => auth.hasPermission(p));
}

/** Lucide-style outline icons, 24 by 24, drawn with the current text colour. */
export const ICONS: Record<IconName, string> = {
  home: 'M3 10.5 12 3l9 7.5V20a1 1 0 0 1-1 1h-5v-6H9v6H4a1 1 0 0 1-1-1z',
  users: 'M16 21v-2a4 4 0 0 0-4-4H6a4 4 0 0 0-4 4v2M9 11a4 4 0 1 0 0-8 4 4 0 0 0 0 8M22 21v-2a4 4 0 0 0-3-3.87M16 3.13a4 4 0 0 1 0 7.75',
  calendar: 'M8 2v4M16 2v4M3 10h18M5 4h14a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2',
  queue: 'M8 6h13M8 12h13M8 18h13M3 6h.01M3 12h.01M3 18h.01',
  flask: 'M9 3h6M10 3v6.5L4.5 19A1.5 1.5 0 0 0 5.8 21h12.4a1.5 1.5 0 0 0 1.3-2L14 9.5V3M7 15h10',
  scan: 'M3 7V5a2 2 0 0 1 2-2h2M17 3h2a2 2 0 0 1 2 2v2M21 17v2a2 2 0 0 1-2 2h-2M7 21H5a2 2 0 0 1-2-2v-2M12 8a4 4 0 1 0 0 8 4 4 0 0 0 0-8',
  pill: 'm10.5 20.5 10-10a4.95 4.95 0 1 0-7-7l-10 10a4.95 4.95 0 1 0 7 7M8.5 8.5l7 7',
  box: 'M21 8 12 3 3 8v8l9 5 9-5zM3 8l9 5 9-5M12 13v8',
  bed: 'M2 4v16M2 8h18a2 2 0 0 1 2 2v10M2 17h20M6 8v9',
  heart: 'M19 14c1.49-1.46 3-3.21 3-5.5A5.5 5.5 0 0 0 16.5 3c-1.76 0-3 .5-4.5 2-1.5-1.5-2.74-2-4.5-2A5.5 5.5 0 0 0 2 8.5c0 2.3 1.5 4.05 3 5.5l7 7z',
  wallet: 'M19 7V4a1 1 0 0 0-1-1H5a2 2 0 0 0 0 4h15a1 1 0 0 1 1 1v4h-3a2 2 0 0 0 0 4h3a1 1 0 0 0 1-1v-2M3 5v14a2 2 0 0 0 2 2h15a1 1 0 0 0 1-1v-4',
  building: 'M6 22V4a2 2 0 0 1 2-2h8a2 2 0 0 1 2 2v18zM6 12H4a2 2 0 0 0-2 2v6a2 2 0 0 0 2 2h2M18 9h2a2 2 0 0 1 2 2v9a2 2 0 0 1-2 2h-2M10 6h4M10 10h4M10 14h4M10 18h4',
  clock: 'M12 22a10 10 0 1 0 0-20 10 10 0 0 0 0 20M12 6v6l4 2',
  tag: 'M12.6 2.6A2 2 0 0 0 11.2 2H4a2 2 0 0 0-2 2v7.2a2 2 0 0 0 .6 1.4l8.7 8.7a2.4 2.4 0 0 0 3.4 0l6.6-6.6a2.4 2.4 0 0 0 0-3.4zM7.5 7.5h.01',
  shield: 'M20 13c0 5-3.5 7.5-7.66 8.95a1 1 0 0 1-.67-.01C7.5 20.5 4 18 4 13V6a1 1 0 0 1 1-1c2 0 4.5-1.2 6.24-2.72a1.17 1.17 0 0 1 1.52 0C14.51 3.81 17 5 19 5a1 1 0 0 1 1 1z',
  file: 'M15 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V7zM14 2v4a2 2 0 0 0 2 2h4M8 13h8M8 17h5',
  'user-plus': 'M16 21v-2a4 4 0 0 0-4-4H6a4 4 0 0 0-4 4v2M9 11a4 4 0 1 0 0-8 4 4 0 0 0 0 8M19 8v6M22 11h-6',
  settings: 'M4 21v-7M4 10V3M12 21v-9M12 8V3M20 21v-5M20 12V3M1 14h6M9 8h6M17 16h6',
  search: 'M11 19a8 8 0 1 0 0-16 8 8 0 0 0 0 16M21 21l-4.3-4.3',
  plus: 'M5 12h14M12 5v14',
  bell: 'M6 8a6 6 0 0 1 12 0c0 7 3 9 3 9H3s3-2 3-9M10.3 21a1.94 1.94 0 0 0 3.4 0',
  menu: 'M4 6h16M4 12h16M4 18h16',
  panel: 'M5 3h14a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2M9 3v18',
  'chevron-down': 'm6 9 6 6 6-6',
  'chevron-left': 'm15 18-6-6 6-6',
  'chevron-right': 'm9 18 6-6-6-6',
  'arrow-right': 'M5 12h14M12 5l7 7-7 7',
  alert: 'm21.73 18-8-14a2 2 0 0 0-3.46 0l-8 14A2 2 0 0 0 4 21h16a2 2 0 0 0 1.73-3M12 9v4M12 17h.01',
  check: 'M20 6 9 17l-5-5',
  logout: 'M9 21H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h4M16 17l5-5-5-5M21 12H9',
  pin: 'M20 10c0 6-8 12-8 12s-8-6-8-12a8 8 0 0 1 16 0M12 13a3 3 0 1 0 0-6 3 3 0 0 0 0 6',
  message: 'M21 15a2 2 0 0 1-2 2H7l-4 4V5a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2zM8 8h8M8 12h5',
  tasks: 'm3 17 2 2 4-4M3 7l2 2 4-4M13 6h8M13 12h8M13 18h8',
  phone: 'M22 16.92v3a2 2 0 0 1-2.18 2 19.8 19.8 0 0 1-8.63-3.07 19.5 19.5 0 0 1-6-6A19.8 19.8 0 0 1 2.12 4.18 2 2 0 0 1 4.11 2h3a2 2 0 0 1 2 1.72c.13.96.36 1.9.7 2.81a2 2 0 0 1-.45 2.11L8.09 9.91a16 16 0 0 0 6 6l1.27-1.27a2 2 0 0 1 2.11-.45c.91.34 1.85.57 2.81.7A2 2 0 0 1 22 16.92',
  user: 'M20 21v-2a4 4 0 0 0-4-4H8a4 4 0 0 0-4 4v2M12 11a4 4 0 1 0 0-8 4 4 0 0 0 0 8',
  close: 'M18 6 6 18M6 6l12 12',
  target: 'M12 22a10 10 0 1 0 0-20 10 10 0 0 0 0 20M12 18a6 6 0 1 0 0-12 6 6 0 0 0 0 12M12 14a2 2 0 1 0 0-4 2 2 0 0 0 0 4'
};

/** "Hospital administrator" from HOSPITAL_ADMIN. */
export function roleName(role: string): string {
  const s = role.replace(/_/g, ' ').toLowerCase();
  return s.charAt(0).toUpperCase() + s.slice(1);
}

/** Up to two initials, for the avatar: the person's own name, never a photo. */
export function initials(fullName: string): string {
  const parts = fullName.replace(/^Dr\.?\s+/i, '').split(/\s+/).filter(Boolean);
  return ((parts[0]?.[0] ?? '') + (parts.length > 1 ? parts[parts.length - 1][0] : '')).toUpperCase();
}
