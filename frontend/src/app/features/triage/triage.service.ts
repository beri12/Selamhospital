import { HttpClient, HttpContext, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, map } from 'rxjs';
import { environment } from '../../../environments/environment';
import { LIVE_ONLY, SHOWS_OWN_ERRORS } from '../../core/http/api.interceptor';
import { ApiResponse } from '../../shared/models/api.models';
import { RecordTriage, TriageAssessment } from './triage.models';

/** The clinical service's triage API. */
@Injectable({ providedIn: 'root' })
export class TriageService {
  private readonly http = inject(HttpClient);
  private readonly base = `${environment.apiBase}/triage`;
  private readonly context = new HttpContext().set(SHOWS_OWN_ERRORS, true);
  /** A triage replayed later would put the patient in the queue at a level that no longer holds. */
  private readonly live = new HttpContext().set(SHOWS_OWN_ERRORS, true).set(LIVE_ONLY, true);

  record(request: RecordTriage): Observable<TriageAssessment> {
    return this.http.post<ApiResponse<TriageAssessment>>(this.base, request, { context: this.live }).pipe(map((r) => r.data));
  }

  ofPatient(patientId: string): Observable<TriageAssessment[]> {
    return this.http
      .get<ApiResponse<TriageAssessment[]>>(this.base, { params: new HttpParams().set('patientId', patientId), context: this.context })
      .pipe(map((r) => r.data));
  }
}
