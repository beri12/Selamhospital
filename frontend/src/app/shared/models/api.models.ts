/** The envelope every Selam service returns. One shape, so one handler. */
export interface ApiResponse<T> {
  success: boolean;
  message?: string;
  data: T;
  error?: ApiError;
  timestamp: string;
  correlationId: string;
}

export interface ApiError {
  code: string;
  message: string;
  details: Array<{ field: string; message: string }>;
}

export interface PageResponse<T> {
  items: T[];
  page: number;
  size: number;
  totalItems: number;
  totalPages: number;
}

export type Sex = 'FEMALE' | 'MALE' | 'OTHER' | 'NOT_RECORDED';

export interface Patient {
  id: string;
  fullName: string;
  firstName: string;
  middleName?: string;
  lastName: string;
  dateOfBirth?: string;
  ageYears?: number;
  sex?: Sex;
  phone?: string;
  preferredLanguage?: string;
  status: 'ACTIVE' | 'INACTIVE' | 'DECEASED' | 'MERGED';
  identifiers: Array<{ type: string; value: string; facilityId?: string }>;
}

export interface DuplicateCandidate {
  patientId: string;
  fullName: string;
  mrn: string;
  detail: string;
  scorePercent: number;
}

/** Local, syncing, synced or failed. Shown on every screen that commits. */
export type SyncState = 'SYNCED' | 'LOCAL' | 'SYNCING' | 'FAILED';
