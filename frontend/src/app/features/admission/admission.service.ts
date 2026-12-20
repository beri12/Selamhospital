import { HttpClient, HttpContext, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, map } from 'rxjs';
import { environment } from '../../../environments/environment';
import { LIVE_ONLY, SHOWS_OWN_ERRORS } from '../../core/http/api.interceptor';
import { ApiResponse } from '../../shared/models/api.models';
import { Admission, AdmissionRequest, Bed, Urgency, Ward, WardType } from './admission.models';

/**
 * The admission service's API. Every write is live only: a bed taken from an
 * offline queue later could put two patients in one bed.
 */
@Injectable({ providedIn: 'root' })
export class AdmissionService {
  private readonly http = inject(HttpClient);
  private readonly api = environment.apiBase;
  private readonly context = new HttpContext().set(SHOWS_OWN_ERRORS, true);
  private readonly live = new HttpContext().set(SHOWS_OWN_ERRORS, true).set(LIVE_ONLY, true);

  board(): Observable<Ward[]> {
    return this.get('/wards');
  }

  createWard(name: string, wardType: WardType, floor?: string): Observable<Ward> {
    return this.post('/wards', { name, wardType, floor: floor || null });
  }

  addBed(wardId: string, label: string, bay?: string): Observable<Ward> {
    return this.post(`/wards/${wardId}/beds`, { label, bay: bay || null });
  }

  bedStatus(bedId: string, status: string, note?: string): Observable<Bed> {
    return this.post(`/beds/${bedId}/status`, { status, note: note || null });
  }

  requests(): Observable<AdmissionRequest[]> {
    return this.get('/admissions/requests');
  }

  request(patientId: string, encounterId: string | null, wardType: WardType, urgency: Urgency, reason: string): Observable<AdmissionRequest> {
    return this.post('/admissions/requests', { patientId, encounterId, wardType, urgency, reason });
  }

  cancel(requestId: string, reason: string): Observable<AdmissionRequest> {
    return this.post(`/admissions/requests/${requestId}/cancel`, { reason });
  }

  admit(requestId: string, bedId: string, admissionType: string): Observable<Admission> {
    return this.post('/admissions', { requestId, bedId, admissionType });
  }

  current(): Observable<Admission[]> {
    return this.get('/admissions');
  }

  ofPatient(patientId: string): Observable<Admission[]> {
    const params = new HttpParams().set('patientId', patientId);
    return this.http.get<ApiResponse<Admission[]>>(`${this.api}/admissions`, { params, context: this.context }).pipe(map((r) => r.data));
  }

  admission(id: string): Observable<Admission> {
    return this.get(`/admissions/${id}`);
  }

  transfer(id: string, bedId: string, reason: string): Observable<Admission> {
    return this.post(`/admissions/${id}/transfer`, { bedId, reason });
  }

  signSummary(id: string, summary: string): Observable<Admission> {
    return this.post(`/admissions/${id}/discharge-summary`, { summary });
  }

  clear(id: string, basis: 'PAID' | 'DEFERRED', reference: string): Observable<Admission> {
    return this.post(`/admissions/${id}/financial-clearance`, { basis, reference });
  }

  discharge(id: string, destination: string): Observable<Admission> {
    return this.post(`/admissions/${id}/discharge`, { destination });
  }

  private get<T>(path: string): Observable<T> {
    return this.http.get<ApiResponse<T>>(`${this.api}${path}`, { context: this.context }).pipe(map((r) => r.data));
  }

  private post<T>(path: string, body: unknown): Observable<T> {
    return this.http.post<ApiResponse<T>>(`${this.api}${path}`, body, { context: this.live }).pipe(map((r) => r.data));
  }
}
