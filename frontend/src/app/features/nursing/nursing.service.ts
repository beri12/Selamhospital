import { HttpClient, HttpContext } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, map } from 'rxjs';
import { environment } from '../../../environments/environment';
import { LIVE_ONLY, SHOWS_OWN_ERRORS } from '../../core/http/api.interceptor';
import { ApiResponse } from '../../shared/models/api.models';
import { Administration, DoseInput, Inpatient, MarLine, Observation, ObservationInput } from './nursing.models';

/**
 * The clinical service's nursing API. Doses carry an idempotency key made
 * when the nurse presses the button, so a retry is the same dose; they are
 * still live only here, because the web workstation keeps no offline queue
 * for medicines (the nurse app does).
 */
@Injectable({ providedIn: 'root' })
export class NursingService {
  private readonly http = inject(HttpClient);
  private readonly base = `${environment.apiBase}/nursing`;
  private readonly context = new HttpContext().set(SHOWS_OWN_ERRORS, true);
  private readonly live = new HttpContext().set(SHOWS_OWN_ERRORS, true).set(LIVE_ONLY, true);

  inpatients(): Observable<Inpatient[]> {
    return this.get('/inpatients');
  }

  chart(patientId: string): Observable<Observation[]> {
    return this.get(`/patients/${patientId}/observations`);
  }

  record(patientId: string, input: ObservationInput): Observable<Observation> {
    return this.post(`/patients/${patientId}/observations`, input);
  }

  observationInError(id: string, reason: string): Observable<Observation> {
    return this.post(`/observations/${id}/entered-in-error`, { reason });
  }

  mar(patientId: string): Observable<MarLine[]> {
    return this.get(`/patients/${patientId}/medications`);
  }

  administer(patientId: string, dose: DoseInput): Observable<Administration> {
    return this.post(`/patients/${patientId}/administrations`, dose);
  }

  witness(id: string): Observable<Administration> {
    return this.post(`/administrations/${id}/witness`, {});
  }

  administrationInError(id: string, reason: string): Observable<Administration> {
    return this.post(`/administrations/${id}/entered-in-error`, { reason });
  }

  private get<T>(path: string): Observable<T> {
    return this.http.get<ApiResponse<T>>(`${this.base}${path}`, { context: this.context }).pipe(map((r) => r.data));
  }

  private post<T>(path: string, body: unknown): Observable<T> {
    return this.http.post<ApiResponse<T>>(`${this.base}${path}`, body, { context: this.live }).pipe(map((r) => r.data));
  }
}
