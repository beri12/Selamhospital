import { HttpClient, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, map } from 'rxjs';
import { environment } from '../../../environments/environment';
import { ApiResponse } from '../../shared/models/api.models';

export interface CareStatus {
  /** Why the user is in the care team here: ATTENDING, CLINICIAN, TRIAGE or NOTE; null when not. */
  relationship: string | null;
  /** Until when an emergency opening lets the user read the record. */
  breakGlassUntil: string | null;
}

export interface BreakGlassGrant {
  id: string;
  patientId: string;
  facilityId: string;
  userId: string;
  userName: string | null;
  reason: string;
  openedAt: string;
  expiresAt: string;
  reviewOutcome: 'APPROPRIATE' | 'INAPPROPRIATE' | null;
  reviewNote: string | null;
  reviewedByName: string | null;
  reviewedAt: string | null;
}

/** Care relationship and break-glass, held by the clinical service. Every call is checked there again. */
@Injectable({ providedIn: 'root' })
export class CareAccessService {
  private readonly http = inject(HttpClient);
  private readonly base = `${environment.apiBase}/care-access`;

  status(patientId: string): Observable<CareStatus> {
    return this.http.get<ApiResponse<CareStatus>>(`${this.base}/patients/${patientId}`).pipe(map((r) => r.data));
  }

  open(patientId: string, reason: string): Observable<BreakGlassGrant> {
    return this.http
      .post<ApiResponse<BreakGlassGrant>>(`${this.base}/patients/${patientId}/break-glass`, { reason })
      .pipe(map((r) => r.data));
  }

  grants(unreviewed: boolean): Observable<BreakGlassGrant[]> {
    return this.http
      .get<ApiResponse<BreakGlassGrant[]>>(`${this.base}/break-glass`, { params: new HttpParams().set('unreviewed', unreviewed) })
      .pipe(map((r) => r.data));
  }

  review(id: string, outcome: 'APPROPRIATE' | 'INAPPROPRIATE', note: string): Observable<BreakGlassGrant> {
    return this.http
      .post<ApiResponse<BreakGlassGrant>>(`${this.base}/break-glass/${id}/review`, { outcome, note: note || undefined })
      .pipe(map((r) => r.data));
  }
}

/** The clinical service's answer when the user is not in the patient's care team. */
export const CARE_RELATIONSHIP_REQUIRED = 'CARE_RELATIONSHIP_REQUIRED';
