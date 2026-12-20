export type Risk = 'LOW' | 'LOW_MEDIUM' | 'MEDIUM' | 'HIGH' | 'INCOMPLETE';

export const RISK_TEXT: Record<Risk, string> = {
  LOW: 'Low',
  LOW_MEDIUM: 'Low-medium: one parameter red',
  MEDIUM: 'Medium: urgent review',
  HIGH: 'High: emergency response',
  INCOMPLETE: 'Incomplete set, not scored'
};

export const CONSCIOUSNESS = [
  { value: 'ALERT', label: 'Alert' },
  { value: 'CONFUSION', label: 'New confusion' },
  { value: 'VOICE', label: 'Responds to voice' },
  { value: 'PAIN', label: 'Responds to pain' },
  { value: 'UNRESPONSIVE', label: 'Unresponsive' }
];

export const NOT_GIVEN = [
  { value: 'REFUSED', label: 'Patient refused' },
  { value: 'NIL_BY_MOUTH', label: 'Nil by mouth' },
  { value: 'UNAVAILABLE', label: 'Medicine not available' },
  { value: 'HELD', label: 'Held on clinical grounds' },
  { value: 'PATIENT_AWAY', label: 'Patient off the ward' },
  { value: 'OTHER', label: 'Other (describe)' }
];

export interface Inpatient {
  patientId: string;
  admissionId: string;
  since: string;
  latestScore?: number | null;
  latestRisk?: Risk | null;
  latestObservedAt?: string | null;
  activeMedicines: number;
}

export interface Observation {
  id: string;
  observedAt: string;
  respiratoryRate?: number | null;
  oxygenSaturation?: number | null;
  onOxygen?: boolean | null;
  systolicBp?: number | null;
  diastolicBp?: number | null;
  heartRate?: number | null;
  consciousness?: string | null;
  temperature?: number | null;
  painScore?: number | null;
  note?: string | null;
  score?: number | null;
  risk: Risk;
  recordedByName?: string;
  errorReason?: string | null;
  errorMarkedByName?: string | null;
}

export interface ObservationInput {
  observedAt: string;
  respiratoryRate?: number | null;
  oxygenSaturation?: number | null;
  onOxygen?: boolean | null;
  systolicBp?: number | null;
  diastolicBp?: number | null;
  heartRate?: number | null;
  consciousness?: string | null;
  temperature?: number | null;
  painScore?: number | null;
  note?: string | null;
}

export interface Administration {
  id: string;
  orderId: string;
  outcome: 'GIVEN' | 'NOT_GIVEN';
  status: 'RECORDED' | 'AWAITING_WITNESS' | 'WITNESSED';
  doseGiven?: string | null;
  route?: string | null;
  administeredAt: string;
  notGivenReason?: string | null;
  note?: string | null;
  allergyOverride?: string | null;
  repeatReason?: string | null;
  controlled: boolean;
  recordedByName?: string;
  witnessedByName?: string | null;
  errorReason?: string | null;
}

export interface MarLine {
  orderId: string;
  medicineCode: string;
  medicineName: string;
  dose?: string;
  route?: string;
  frequency?: string;
  durationDays?: number | null;
  instructions?: string | null;
  orderedByName?: string;
  orderedAt: string;
  controlled: boolean;
  allergyWarning?: string | null;
  lastGivenAt?: string | null;
  administrations: Administration[];
}

export interface DoseInput {
  orderId: string;
  idempotencyKey: string;
  outcome: 'GIVEN' | 'NOT_GIVEN';
  administeredAt: string;
  doseGiven?: string | null;
  notGivenReason?: string | null;
  note?: string | null;
  allergyOverride?: string | null;
  repeatReason?: string | null;
}
