export type WardType = 'MEDICAL' | 'SURGICAL' | 'MATERNITY' | 'PAEDIATRIC' | 'ICU' | 'ISOLATION' | 'RECOVERY';
export type Urgency = 'ROUTINE' | 'URGENT' | 'EMERGENCY';
export type BedStatus = 'FREE' | 'OCCUPIED' | 'CLEANING' | 'ISOLATION' | 'OUT_OF_SERVICE';

export const WARD_TYPES: { value: WardType; label: string }[] = [
  { value: 'MEDICAL', label: 'Medical' },
  { value: 'SURGICAL', label: 'Surgical' },
  { value: 'MATERNITY', label: 'Maternity' },
  { value: 'PAEDIATRIC', label: 'Paediatric' },
  { value: 'ICU', label: 'Intensive care' },
  { value: 'ISOLATION', label: 'Isolation' },
  { value: 'RECOVERY', label: 'Recovery' }
];

export const BED_STATUS_TEXT: Record<BedStatus, string> = {
  FREE: 'Free',
  OCCUPIED: 'Occupied',
  CLEANING: 'Being cleaned',
  ISOLATION: 'Kept for isolation',
  OUT_OF_SERVICE: 'Out of service'
};

export const DESTINATIONS = [
  { value: 'HOME', label: 'Home' },
  { value: 'REFERRED', label: 'Referred to another facility' },
  { value: 'AGAINST_ADVICE', label: 'Left against medical advice' },
  { value: 'DECEASED', label: 'Deceased' }
];

export interface Occupant {
  admissionId: string;
  patientId: string;
  admittedAt: string;
  attendingDoctorName?: string;
  status: string;
}

export interface Bed {
  id: string;
  label: string;
  bay?: string;
  status: BedStatus;
  statusNote?: string;
  occupant?: Occupant | null;
}

export interface Ward {
  id: string;
  name: string;
  wardType: WardType;
  floor?: string;
  active: boolean;
  free: number;
  beds: Bed[];
}

export interface AdmissionRequest {
  id: string;
  patientId: string;
  encounterId?: string;
  wardType: WardType;
  urgency: Urgency;
  reason: string;
  status: string;
  requestedByName?: string;
  requestedAt: string;
  cancelReason?: string;
}

export interface Stay {
  wardId: string;
  wardName: string;
  bedId: string;
  bedLabel: string;
  from: string;
  to?: string | null;
  assignedByName?: string;
}

export interface Transfer {
  fromBed: string;
  toBed: string;
  reason: string;
  transferredByName?: string;
  at: string;
}

export interface Admission {
  id: string;
  patientId: string;
  requestId: string;
  encounterId?: string;
  status: 'ADMITTED' | 'DISCHARGE_PLANNED' | 'DISCHARGED';
  admissionType: string;
  admittedAt: string;
  admittedByName?: string;
  attendingDoctorName?: string;
  reason: string;
  current?: Stay | null;
  stays: Stay[];
  transfers: Transfer[];
  dischargeSummary?: string | null;
  summarySignedByName?: string | null;
  summarySignedAt?: string | null;
  clearanceBasis?: 'PAID' | 'DEFERRED' | null;
  clearanceReference?: string | null;
  clearedByName?: string | null;
  clearedAt?: string | null;
  dischargedAt?: string | null;
  dischargedByName?: string | null;
  destination?: string | null;
}

export function wardTypeLabel(t: string): string {
  return WARD_TYPES.find((w) => w.value === t)?.label ?? t;
}
