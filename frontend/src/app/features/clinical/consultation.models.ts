import { TriageAssessment, Vital, Vitals } from '../triage/triage.models';

export type Section = 'HISTORY' | 'EXAMINATION' | 'ASSESSMENT' | 'PLAN' | 'NURSING';
export type EncounterStatus = 'IN_PROGRESS' | 'SIGNED' | 'CANCELLED';
export type CodingSystem = 'ICD-11' | 'ICD-10';
export type DiagnosisRank = 'PRIMARY' | 'SECONDARY';

/** The sections in the order a consultation is written. */
export const SECTIONS: Array<{ key: Section; label: string; hint: string }> = [
  { key: 'HISTORY', label: 'History', hint: 'Presenting complaint, history of present illness, relevant past history' },
  { key: 'EXAMINATION', label: 'Examination', hint: 'Findings on examination' },
  { key: 'ASSESSMENT', label: 'Assessment', hint: 'Your clinical impression' },
  { key: 'PLAN', label: 'Plan', hint: 'Investigations, treatment, advice and follow-up' },
  { key: 'NURSING', label: 'Nursing', hint: 'Nursing observations and care given' }
];

export interface Note {
  id: string;
  section: Section | 'ADDENDUM';
  content: string;
  version: number;
  supersedesId?: string;
  authorId: string;
  authorName?: string;
  writtenAt: string;
}

export interface Diagnosis {
  id: string;
  codingSystem: CodingSystem;
  code: string;
  name: string;
  rank: DiagnosisRank;
  recordedBy: string;
  recordedByName?: string;
  recordedAt: string;
  withdrawnAt?: string | null;
}

export interface Encounter {
  id: string;
  patientId: string;
  ticketId?: string;
  appointmentId?: string;
  encounterType: string;
  status: EncounterStatus;
  clinicianId: string;
  clinicianName?: string;
  startedAt: string;
  signedAt?: string | null;
  signedByName?: string | null;
  cancelledAt?: string | null;
  cancelReason?: string | null;
  triage?: TriageAssessment | null;
  notes: Note[];
  addenda: Note[];
  diagnoses: Diagnosis[];
  vitals: Vital[];
}

export interface EncounterSummary {
  id: string;
  encounterType: string;
  status: EncounterStatus;
  clinicianName?: string;
  startedAt: string;
  signedAt?: string | null;
  primaryDiagnosis?: string | null;
}

export interface StartConsultation {
  patientId: string;
  ticketId?: string;
  appointmentId?: string;
}

export interface AddDiagnosis {
  codingSystem: CodingSystem;
  code: string;
  name: string;
  rank: DiagnosisRank;
}

export type { Vitals };

/** One line of a doctor's own list. It carries no clinical content. */
export interface RecentConsultation {
  id: string;
  patientId: string;
  encounterType: string;
  status: 'IN_PROGRESS' | 'SIGNED';
  startedAt: string;
  signedAt: string | null;
}
