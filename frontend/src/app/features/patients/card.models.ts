import { Patient } from '../../shared/models/api.models';

export type CardIssueReason = 'FIRST' | 'LOST' | 'DAMAGED' | 'DETAILS_CHANGED';

export const REPLACEMENT_REASONS: Array<{ value: CardIssueReason; label: string }> = [
  { value: 'LOST', label: 'Lost' },
  { value: 'DAMAGED', label: 'Damaged or did not print' },
  { value: 'DETAILS_CHANGED', label: 'Details changed' }
];

/** What is printed. Both barcodes carry masterIdentifier and nothing else. */
export interface PatientCard {
  issueId: string;
  issueNumber: number;
  reason: CardIssueReason;
  patientId: string;
  fullName: string;
  sex?: string;
  dateOfBirth?: string;
  dateOfBirthEstimated: boolean;
  ageYears?: number;
  masterIdentifier: string;
  mrn?: string;
  mrnFacilityId?: string;
  facilityId: string;
  issuedAt: string;
  issuedBy: string;
}

export interface CardIssue {
  issueId: string;
  issueNumber: number;
  reason: CardIssueReason;
  facilityId: string;
  masterIdentifier: string;
  mrn?: string;
  issuedBy: string;
  issuedAt: string;
}

export interface CardLookup {
  id: string;
  matchedType: 'MASTER' | 'MRN';
  mergedFromId?: string;
  patient: Patient;
}
