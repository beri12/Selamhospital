/** The laboratory service's shapes, as its API returns them. */

export type Stage = 'collect' | 'receive' | 'enter' | 'verify' | 'released';
export type Priority = 'ROUTINE' | 'URGENT' | 'STAT';
export type Flag = 'NORMAL' | 'LOW' | 'HIGH' | 'PANIC_LOW' | 'PANIC_HIGH';

export interface RangeDef {
  sex: 'FEMALE' | 'MALE' | null;
  ageFromYears: number | null;
  ageToYears: number | null;
  low: number | string | null;
  high: number | string | null;
  criticalLow: number | string | null;
  criticalHigh: number | string | null;
  label?: string;
}

export interface AnalyteDef {
  code: string;
  name: string;
  resultType: 'NUMERIC' | 'TEXT';
  unit: string | null;
  decimals: number | null;
  ranges: RangeDef[];
  /** International code of what is measured, as the laboratory mapped it. */
  loincCode?: string | null;
}

/** What a doctor and a collector need to know about a test, and its other names. */
export interface TestDetails {
  description: string | null;
  container: string | null;
  collectionInstructions: string | null;
  method: string | null;
  loincCode: string | null;
  synonyms: string[];
}

export interface LabTest extends TestDetails {
  id: string;
  code: string;
  name: string;
  specimenType: string;
  department: string;
  turnaroundMinutes: number;
  active: boolean;
  version: number;
  analytes: AnalyteDef[];
}

export interface TestRequest extends TestDetails {
  code: string;
  name: string;
  specimenType: string;
  department: string;
  turnaroundMinutes: number;
  active: boolean;
  analytes: AnalyteDef[];
  version: number | null;
}

/** A test found by a search, with why it was found. */
export interface TestHit {
  id: string;
  code: string;
  name: string;
  description: string | null;
  department: string;
  specimenType: string;
  container: string | null;
  collectionInstructions: string | null;
  turnaroundMinutes: number;
  matched: string | null;
  partOf: string | null;
  favourite: boolean;
  orderedByYou: number;
  measures: Array<{ code: string; name: string }>;
}

export interface TestSearchResult {
  tests: TestHit[];
  /** Nothing matched as typed; these are the nearest names. */
  approximate: boolean;
  departments: string[];
}

export interface StarterTest {
  code: string;
  name: string;
  department: string;
  specimenType: string;
  listed: boolean;
}

/** Whether ordering {@code panel} already gives everything {@code test} measures, from the same specimen. */
export function covers(panel: TestHit, test: TestHit): boolean {
  const measured = new Set(panel.measures.map((m) => m.code));
  return panel.id !== test.id && panel.specimenType === test.specimenType && test.measures.length > 0
    && test.measures.every((m) => measured.has(m.code));
}

/** "30 min", "2 hours", "3 days". */
export function turnaround(minutes: number): string {
  if (minutes < 60) return `${minutes} min`;
  const [n, unit] = minutes < 1440 ? [minutes / 60, 'hour'] : [minutes / 1440, 'day'];
  const shown = Math.round(n * 10) / 10;
  return `${shown} ${unit}${shown === 1 ? '' : 's'}`;
}

export const PRIORITY_NAME: Record<string, string> = { STAT: 'Stat', URGENT: 'Urgent', ROUTINE: 'Routine' };
export const PRIORITY_STYLE: Record<string, string> = {
  STAT: 'bg-[#C0392B] text-white', URGENT: 'bg-[#E67E22] text-white', ROUTINE: 'bg-canvas text-slate'
};

export type ConfirmedBy = 'PATIENT' | 'RELATIVE' | 'STAFF';
export type ProblemReason = 'ABSENT' | 'DECLINED' | 'NOT_PREPARED' | 'DIFFICULT' | 'NO_SUPPLIES' | 'OTHER';
export type SpecimenCondition = 'GOOD' | 'HAEMOLYSED' | 'CLOTTED' | 'LIPAEMIC' | 'ICTERIC' | 'LOW_VOLUME' | 'LEAKING' | 'OTHER';

export const PROBLEM_TEXT: Record<ProblemReason, string> = {
  ABSENT: 'Patient not there', DECLINED: 'Patient declined', NOT_PREPARED: 'Not fasting or not prepared',
  DIFFICULT: 'Could not draw enough', NO_SUPPLIES: 'No tube or supplies', OTHER: 'Other'
};
export const CONDITION_TEXT: Record<SpecimenCondition, string> = {
  GOOD: 'Good', HAEMOLYSED: 'Haemolysed', CLOTTED: 'Clotted', LIPAEMIC: 'Lipaemic', ICTERIC: 'Icteric',
  LOW_VOLUME: 'Too little', LEAKING: 'Leaking', OTHER: 'Other'
};

/** Who said the patient's name, and what else was compared with the record. */
export interface IdentityCheck {
  nameConfirmed: boolean;
  confirmedBy: ConfirmedBy;
  confirmedByName: string | null;
  cardNumber: string | null;
  dateOfBirth: string | null;
}

export interface CollectionProblem {
  reason: ProblemReason;
  note: string | null;
  recordedByName: string | null;
  recordedAt: string;
}

export interface WaitingSpecimen {
  id: string;
  patientId: string;
  testName: string;
  specimenType: string;
  container: string | null;
  collectionInstructions: string | null;
  priority: Priority;
  orderedAt: string;
  orderingClinicianName: string | null;
  clinicalIndication: string | null;
  instructions: string | null;
  rejectionReason: string | null;
  rejectedAt: string | null;
  problem: CollectionProblem | null;
}

export interface CollectedSpecimen {
  sampleId: string;
  orderId: string;
  patientId: string;
  testName: string;
  specimenType: string;
  barcode: string;
  collectedAt: string;
  collectedByName: string | null;
  labelsPrinted: number;
}

export interface CollectionLists { waiting: WaitingSpecimen[]; collected: CollectedSpecimen[] }

export interface TubeLabel {
  sampleId: string;
  barcode: string;
  patientName: string;
  dateOfBirth: string | null;
  sex: string | null;
  mrn: string | null;
  testName: string;
  specimenType: string;
  priority: Priority;
  collectedAt: string;
  printNumber: number;
}

/** "Name and card, said by the patient". Null for a specimen taken before the check was recorded. */
export function identityText(s: Sample): string | null {
  if (!s.identityConfirmedBy) return null;
  const checked = ['name', ...(s.identityChecks ?? '').split(',').map((c) => (c === 'CARD' ? 'card' : 'date of birth'))];
  const by = s.identityConfirmedBy === 'PATIENT' ? 'the patient' : s.identityConfirmedByName;
  return `Identity checked by ${checked.slice(0, -1).join(', ')} and ${checked.at(-1)}, with ${by}`;
}

export interface Sample {
  id: string;
  barcode: string;
  specimenType: string;
  status: 'COLLECTED' | 'RECEIVED' | 'REJECTED';
  collectedAt: string;
  collectedByName: string | null;
  receivedAt: string | null;
  receivedByName: string | null;
  rejectionReason: string | null;
  rejectedAt: string | null;
  identityConfirmedBy: ConfirmedBy | null;
  identityConfirmedByName: string | null;
  identityChecks: string | null;
  condition: SpecimenCondition | null;
  conditionNote: string | null;
}

export interface Result {
  id: string;
  entryId: string;
  analyteCode: string;
  analyteName: string;
  numericValue: number | null;
  textValue: string | null;
  unit: string | null;
  referenceLow: number | null;
  referenceHigh: number | null;
  rangeLabel: string | null;
  flag: Flag | null;
  status: 'ENTERED' | 'VERIFIED';
  enteredByName: string | null;
  enteredAt: string;
  verifiedByName: string | null;
  verifiedAt: string | null;
  criticalCalledAt: string | null;
  criticalCalledTo: string | null;
  amendmentReason: string | null;
  source: 'MANUAL' | 'ANALYSER';
  analyserName: string | null;
  analyserReadingId: string | null;
}

export interface LabOrder {
  id: string;
  clinicalOrderId: string | null;
  encounterId: string;
  patientId: string;
  testId: string | null;
  testCode: string;
  testName: string;
  specimenType: string | null;
  priority: Priority;
  status: 'AWAITING_COLLECTION' | 'COLLECTED' | 'RECEIVED' | 'RESULTED' | 'RELEASED' | 'REFUSED';
  refusedReason: string | null;
  orderedAt: string;
  orderingClinicianName: string | null;
  releasedAt: string | null;
  amended: boolean;
  awaitingReview: boolean;
  reviewedByName: string | null;
  reviewedAt: string | null;
  pendingEntry: boolean;
  criticalPending: boolean;
  samples: Sample[];
  collectionProblems: CollectionProblem[];
  results: Result[];
  clinicalIndication: string | null;
  instructions: string | null;
  container: string | null;
  collectionInstructions: string | null;
}

export interface WorklistRow {
  id: string;
  patientId: string;
  encounterId: string;
  testCode: string;
  testName: string;
  specimenType: string | null;
  priority: Priority;
  status: string;
  orderedAt: string;
  orderingClinicianName: string | null;
  barcode: string | null;
  amendment: boolean;
  criticalPending: boolean;
  releasedAt: string | null;
  /** An analyser has sent something for the specimen. */
  analyserSent: boolean;
}

/** A value typed in, or the analyser reading being accepted; never both. */
/** A released result waiting for the ordering doctor's review. The values are on the consultation. */
export interface ReviewRow {
  id: string;
  patientId: string;
  encounterId: string;
  testName: string;
  priority: Priority;
  releasedAt: string;
  critical: boolean;
  abnormal: boolean;
}

export interface ResultValue {
  analyteCode: string;
  analyserReadingId?: string;
  numericValue?: string | null;
  textValue?: string | null;
}

/** The newest an analyser sent for one analyte: a value that can be used, or the problem with it. */
export interface AnalyserReading {
  id: string;
  analyteCode: string;
  analyserName: string;
  sentValue: string | null;
  sentUnit: string | null;
  flags: string | null;
  receivedAt: string;
  analysedAt: string | null;
  numericValue: number | null;
  textValue: string | null;
  problem: string | null;
}

export interface OrderReadings {
  readings: AnalyserReading[];
  unmappedCodes: string[];
}

export type AnalyserProtocol = 'HL7_V2' | 'ASTM';

export interface AnalyserCode {
  code: string;
  testCode: string;
  testName?: string;
  analyteCode: string;
  analyteName?: string | null;
  unit: string | null;
}

export interface Analyser {
  id: string;
  name: string;
  protocol: AnalyserProtocol;
  sender: string;
  address: string | null;
  active: boolean;
  version: number;
  lastMessageAt: string | null;
  codes: AnalyserCode[];
}

export type AnalyserRequest = Pick<Analyser, 'name' | 'protocol' | 'sender' | 'address' | 'active' | 'codes'> & { version: number | null };

export type RunState = 'MATCHED' | 'QC' | 'TEST' | 'SPECIMEN_UNKNOWN' | 'SPECIMEN_AMBIGUOUS' | 'SPECIMEN_REJECTED';

export interface AnalyserRun {
  id: string;
  analyserId: string;
  analyserName: string;
  receivedAt: string;
  state: RunState;
  specimenIds: string | null;
  readings: Array<{ code: string; name: string | null; value: string | null; unit: string | null; flags: string | null; status: string | null }>;
}

export const RUN_STATE_TEXT: Record<RunState, string> = {
  MATCHED: 'Matched to its specimen',
  QC: 'Control run, not a patient',
  TEST: 'Training or test message, not a patient',
  SPECIMEN_UNKNOWN: 'No specimen here has that barcode',
  SPECIMEN_AMBIGUOUS: 'Names more than one specimen',
  SPECIMEN_REJECTED: 'That specimen was rejected'
};

export interface ClinicalOrder {
  id: string;
  orderType: string;
  itemCode: string;
  itemName: string;
  priority: Priority;
  status: string;
  orderedAt: string;
}

export const STATUS_TEXT: Record<LabOrder['status'], string> = {
  AWAITING_COLLECTION: 'To collect',
  COLLECTED: 'Collected',
  RECEIVED: 'In the laboratory',
  RESULTED: 'Results being checked',
  RELEASED: 'Released',
  REFUSED: 'Refused by the laboratory'
};

export const FLAG_TEXT: Record<Flag, string> = {
  NORMAL: 'Normal', LOW: 'Low', HIGH: 'High', PANIC_LOW: 'Critically low', PANIC_HIGH: 'Critically high'
};

export function critical(flag: Flag | null | undefined): boolean {
  return flag === 'PANIC_LOW' || flag === 'PANIC_HIGH';
}

/** Tailwind classes for a flag; critical values are also marked in words, never by colour alone. */
export function flagStyle(flag: Flag | null | undefined): string {
  if (critical(flag)) return 'bg-[#C0392B] text-white';
  if (flag === 'LOW' || flag === 'HIGH') return 'bg-warning-soft text-caution border border-warning/40';
  if (flag === 'NORMAL') return 'bg-canvas text-slate';
  return '';
}

/** "12 to 16 g/dL", "under 5", "over 3", or empty when there is no range. */
export function rangeText(r: Pick<Result, 'referenceLow' | 'referenceHigh' | 'unit'>): string {
  const unit = r.unit ? ` ${r.unit}` : '';
  if (r.referenceLow != null && r.referenceHigh != null) return `${r.referenceLow} to ${r.referenceHigh}${unit}`;
  if (r.referenceHigh != null) return `up to ${r.referenceHigh}${unit}`;
  if (r.referenceLow != null) return `from ${r.referenceLow}${unit}`;
  return '';
}
