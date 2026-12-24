export type RecordStatus = 'ACTIVE' | 'INACTIVE';
export type FacilityType = 'HOSPITAL' | 'BRANCH' | 'CLINIC' | 'SPECIALTY_CENTRE' | 'LABORATORY' | 'PHARMACY';
export type DepartmentType = 'CLINICAL' | 'DIAGNOSTIC' | 'PHARMACY' | 'NURSING' | 'SUPPORT' | 'ADMINISTRATIVE' | 'FINANCE';
export type LocationType =
  | 'RECEPTION_DESK' | 'TRIAGE_BAY' | 'CONSULTATION_ROOM' | 'WARD' | 'THEATRE' | 'LAB_BENCH'
  | 'SAMPLE_COLLECTION' | 'IMAGING_ROOM' | 'PHARMACY_COUNTER' | 'CASHIER_COUNTER' | 'OFFICE' | 'OTHER';
export type ServiceCategory =
  | 'REGISTRATION' | 'CONSULTATION' | 'LABORATORY' | 'IMAGING' | 'PROCEDURE' | 'BED_DAY' | 'NURSING'
  | 'PHARMACY_FEE' | 'OTHER';
export type PayerCategory = 'CASH' | 'INSURANCE' | 'CORPORATE' | 'STAFF';
export type TariffStatus = 'DRAFT' | 'APPROVED' | 'REJECTED';

export const FACILITY_TYPES: FacilityType[] = ['HOSPITAL', 'BRANCH', 'CLINIC', 'SPECIALTY_CENTRE', 'LABORATORY', 'PHARMACY'];
export const DEPARTMENT_TYPES: DepartmentType[] = ['CLINICAL', 'DIAGNOSTIC', 'PHARMACY', 'NURSING', 'SUPPORT', 'ADMINISTRATIVE', 'FINANCE'];
export const LOCATION_TYPES: LocationType[] = [
  'RECEPTION_DESK', 'TRIAGE_BAY', 'CONSULTATION_ROOM', 'WARD', 'THEATRE', 'LAB_BENCH', 'SAMPLE_COLLECTION',
  'IMAGING_ROOM', 'PHARMACY_COUNTER', 'CASHIER_COUNTER', 'OFFICE', 'OTHER'
];
export const SERVICE_CATEGORIES: ServiceCategory[] = [
  'REGISTRATION', 'CONSULTATION', 'LABORATORY', 'IMAGING', 'PROCEDURE', 'BED_DAY', 'NURSING', 'PHARMACY_FEE', 'OTHER'
];
export const PAYER_CATEGORIES: PayerCategory[] = ['CASH', 'INSURANCE', 'CORPORATE', 'STAFF'];

/** HOSPITAL_ADMIN becomes "Hospital admin". */
export function label(value: string): string {
  const words = value.toLowerCase().split('_').join(' ');
  return words.charAt(0).toUpperCase() + words.slice(1);
}

export interface OrganizationProfile {
  organizationId: string;
  legalName: string;
  displayName: string;
  countryCode: string;
  defaultCurrency: string;
  timeZone: string;
  taxIdentifier?: string;
  phone?: string;
  email?: string;
  address?: string;
  version: number;
}

export interface FacilityDetails {
  region?: string;
  city?: string;
  subCity?: string;
  woreda?: string;
  addressLine?: string;
  phone?: string;
  email?: string;
  licenceNumber?: string;
}

export interface Facility {
  id: string;
  parentId: string | null;
  code: string;
  name: string;
  type: FacilityType;
  status: RecordStatus;
  timeZone: string;
  details: FacilityDetails;
  version: number;
}

export interface Department {
  id: string;
  facilityId: string;
  code: string;
  name: string;
  type: DepartmentType;
  status: RecordStatus;
}

export interface Location {
  id: string;
  facilityId: string;
  departmentId: string;
  code: string;
  name: string;
  type: LocationType;
  capacity: number | null;
  status: RecordStatus;
}

export interface BillableService {
  id: string;
  code: string;
  name: string;
  category: ServiceCategory;
  status: RecordStatus;
}

export interface Tariff {
  id: string;
  serviceId: string;
  facilityId: string | null;
  payerCategory: PayerCategory;
  amount: number;
  currency: string;
  effectiveFrom: string;
  effectiveTo: string | null;
  status: TariffStatus;
  reason: string;
  createdBy: string;
  createdAt: string;
  decidedBy: string | null;
  decisionNote: string | null;
}
