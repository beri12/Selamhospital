/** The radiology service's shapes, as its API returns them. */

export type Stage = 'requested' | 'scheduled' | 'in-progress' | 'to-report' | 'reported';
export type Priority = 'ROUTINE' | 'URGENT' | 'STAT';
export type ContrastPolicy = 'NONE' | 'OPTIONAL' | 'REQUIRED';
export type ExamStatus =
  'REFUSED' | 'REQUESTED' | 'SCHEDULED' | 'ARRIVED' | 'IN_PROGRESS' | 'COMPLETED' | 'REPORTED' | 'CANCELLED';

export interface Procedure {
  id: string;
  code: string;
  name: string;
  modality: string;
  bodyPart: string | null;
  contrast: ContrastPolicy;
  durationMinutes: number;
  preparation: string | null;
  active: boolean;
  version: number;
  updatedAt: string;
}

export interface ProcedureRequest {
  code: string;
  name: string;
  modality: string;
  bodyPart: string | null;
  contrast: ContrastPolicy;
  durationMinutes: number;
  preparation: string | null;
  active: boolean;
  version: number | null;
}

export interface Contrast {
  id: string;
  agent: string;
  dose: number;
  unit: string;
  route: string;
  reaction: 'NONE' | 'MILD' | 'MODERATE' | 'SEVERE';
  reactionNotes: string | null;
  givenAt: string;
  recordedByName: string | null;
}

export interface Report {
  id: string;
  kind: 'REPORT' | 'ADDENDUM';
  findings: string | null;
  impression: string;
  status: 'DRAFT' | 'SIGNED';
  authorName: string | null;
  updatedAt: string;
  signedAt: string | null;
  version: number;
}

export interface Exam {
  id: string;
  clinicalOrderId: string | null;
  encounterId: string;
  patientId: string;
  procedureCode: string;
  procedureName: string;
  modality: string | null;
  contrastPolicy: ContrastPolicy | null;
  priority: Priority;
  status: ExamStatus;
  refusedReason: string | null;
  orderedAt: string;
  orderedByName: string | null;
  /** The doctor's question, which the report answers. */
  clinicalQuestion: string | null;
  accessionNumber: string | null;
  scheduledAt: string | null;
  room: string | null;
  scheduledByName: string | null;
  arrivedAt: string | null;
  arrivedByName: string | null;
  startedAt: string | null;
  startedByName: string | null;
  completedAt: string | null;
  completedByName: string | null;
  studyInstanceUid: string | null;
  seriesCount: number | null;
  imageCount: number | null;
  cancelledAt: string | null;
  cancelledReason: string | null;
  awaitingReview: boolean;
  reviewedByName: string | null;
  reviewedAt: string | null;
  pacsPatientId: string | null;
  stationAet: string | null;
  worklistStatus: 'SENT' | 'FAILED' | 'REMOVED' | null;
  worklistError: string | null;
  imageIssue: string | null;
  imagesCheckedAt: string | null;
  viewerUrl: string | null;
  /** A PACS is connected to the radiology service, so images are looked for and needed before signing. */
  pacsConnected: boolean;
  contrast: Contrast[];
  reports: Report[];
}

export interface WorklistRow {
  id: string;
  patientId: string;
  procedureCode: string;
  procedureName: string;
  modality: string | null;
  priority: Priority;
  status: ExamStatus;
  orderedAt: string;
  orderedByName: string | null;
  accessionNumber: string | null;
  scheduledAt: string | null;
  room: string | null;
  draftStarted: boolean;
}

export interface ContrastRequest {
  agent: string;
  dose: string;
  unit: string;
  route: string;
  reaction: Contrast['reaction'];
  reactionNotes: string | null;
}

/** The modalities the radiology service accepts, by their DICOM codes. */
export const MODALITIES: Array<[string, string]> = [
  ['CT', 'CT'], ['MR', 'MRI'], ['DX', 'Digital X-ray'], ['CR', 'Computed radiography'], ['US', 'Ultrasound'],
  ['MG', 'Mammography'], ['XA', 'Angiography'], ['NM', 'Nuclear medicine'], ['PT', 'PET'], ['RF', 'Fluoroscopy']
];

export const STATUS_TEXT: Record<ExamStatus, string> = {
  REFUSED: 'Refused by radiology',
  REQUESTED: 'Requested, not yet booked',
  SCHEDULED: 'Booked',
  ARRIVED: 'Patient arrived',
  IN_PROGRESS: 'Being scanned',
  COMPLETED: 'Scanned, awaiting the report',
  REPORTED: 'Reported',
  CANCELLED: 'Cancelled'
};

export const REACTION_TEXT: Record<Contrast['reaction'], string> = {
  NONE: 'No reaction', MILD: 'Mild reaction', MODERATE: 'Moderate reaction', SEVERE: 'Severe reaction'
};

export function modalityName(code: string | null | undefined): string {
  return MODALITIES.find(([c]) => c === code)?.[1] ?? code ?? '';
}

/** The signed report, if there is one; addenda are separate. */
export function signedReport(e: Pick<Exam, 'reports'>): Report | undefined {
  return e.reports.find((r) => r.kind === 'REPORT' && r.status === 'SIGNED');
}

export function addenda(e: Pick<Exam, 'reports'>): Report[] {
  return e.reports.filter((r) => r.kind === 'ADDENDUM');
}

export function draft(e: Pick<Exam, 'reports'>): Report | undefined {
  return e.reports.find((r) => r.kind === 'REPORT' && r.status === 'DRAFT');
}

/** The time zone's offset from UTC at an instant, in milliseconds. */
function offsetAt(utcMs: number, timeZone: string): number {
  const parts = new Intl.DateTimeFormat('en-US', {
    timeZone, hourCycle: 'h23', year: 'numeric', month: '2-digit', day: '2-digit',
    hour: '2-digit', minute: '2-digit', second: '2-digit'
  }).formatToParts(new Date(utcMs));
  const n = (type: string) => Number(parts.find((p) => p.type === type)?.value);
  return Date.UTC(n('year'), n('month') - 1, n('day'), n('hour'), n('minute'), n('second')) - utcMs;
}

/**
 * The instant at which the clocks in a time zone show this date and time, so
 * a booking typed at 09:10 means 09:10 at the branch, wherever the screen is.
 * Without a zone, the screen's own zone is used.
 */
export function instantAt(date: string, time: string, timeZone: string | undefined): string {
  const [y, mo, d] = date.split('-').map(Number);
  const [h, mi] = time.split(':').map(Number);
  if (!timeZone) return new Date(y, mo - 1, d, h, mi).toISOString();
  const wall = Date.UTC(y, mo - 1, d, h, mi);
  let utc = wall - offsetAt(wall, timeZone);
  utc = wall - offsetAt(utc, timeZone);
  return new Date(utc).toISOString();
}

/** Today's date at the branch, as yyyy-mm-dd. */
export function todayIn(timeZone: string | undefined): string {
  return new Intl.DateTimeFormat('en-CA', { timeZone: timeZone || undefined, year: 'numeric', month: '2-digit', day: '2-digit' })
    .format(new Date());
}

/** The date (yyyy-mm-dd) and time (hh:mm) the branch's clocks show at an instant, to fill a form. */
export function wallClock(instant: string, timeZone: string | undefined): { date: string; time: string } {
  const at = new Date(instant);
  const date = new Intl.DateTimeFormat('en-CA', { timeZone: timeZone || undefined, year: 'numeric', month: '2-digit', day: '2-digit' })
    .format(at);
  const time = new Intl.DateTimeFormat('en-GB', { timeZone: timeZone || undefined, hour: '2-digit', minute: '2-digit', hourCycle: 'h23' })
    .format(at);
  return { date, time };
}
