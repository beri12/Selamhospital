import { HttpClient, HttpContext, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, map } from 'rxjs';
import { environment } from '../../../environments/environment';
import { LIVE_ONLY, SHOWS_OWN_ERRORS } from '../../core/http/api.interceptor';
import { ApiResponse } from '../../shared/models/api.models';
import { AddDiagnosis, Encounter, EncounterSummary, Note, RecentConsultation, Section, StartConsultation, Vitals } from './consultation.models';

/**
 * The clinical service's consultation API. Every write is live only: a note
 * or a signature replayed later, after others have written, could contradict
 * what the record showed when it was made.
 */
@Injectable({ providedIn: 'root' })
export class ConsultationService {
  private readonly http = inject(HttpClient);
  private readonly base = `${environment.apiBase}/encounters`;
  private readonly context = new HttpContext().set(SHOWS_OWN_ERRORS, true);
  private readonly live = new HttpContext().set(SHOWS_OWN_ERRORS, true).set(LIVE_ONLY, true);

  start(request: StartConsultation): Observable<Encounter> {
    return this.write(this.http.post<ApiResponse<Encounter>>(this.base, request, { context: this.live }));
  }

  get(id: string): Observable<Encounter> {
    return this.http.get<ApiResponse<Encounter>>(`${this.base}/${id}`, { context: this.context }).pipe(map((r) => r.data));
  }

  ofPatient(patientId: string): Observable<EncounterSummary[]> {
    return this.http
      .get<ApiResponse<EncounterSummary[]>>(this.base, { params: new HttpParams().set('patientId', patientId), context: this.context })
      .pipe(map((r) => r.data));
  }

  /** The signed-in doctor's own: those still to sign first, then the newest. */
  mine(): Observable<RecentConsultation[]> {
    return this.http.get<ApiResponse<RecentConsultation[]>>(`${this.base}/mine`, { context: this.context }).pipe(map((r) => r.data));
  }

  versions(id: string, section: Section): Observable<Note[]> {
    return this.http
      .get<ApiResponse<Note[]>>(`${this.base}/${id}/notes`, { params: new HttpParams().set('section', section), context: this.context })
      .pipe(map((r) => r.data));
  }

  /** {@code replaces} is the version the writer was looking at; null for a section not yet written. */
  saveNote(id: string, section: Section, content: string, replaces: string | null): Observable<Encounter> {
    return this.write(this.http.put<ApiResponse<Encounter>>(`${this.base}/${id}/notes`, { section, content, replaces }, { context: this.live }));
  }

  vitals(id: string, vitals: Vitals): Observable<Encounter> {
    return this.write(this.http.post<ApiResponse<Encounter>>(`${this.base}/${id}/vitals`, vitals, { context: this.live }));
  }

  addDiagnosis(id: string, request: AddDiagnosis): Observable<Encounter> {
    return this.write(this.http.post<ApiResponse<Encounter>>(`${this.base}/${id}/diagnoses`, request, { context: this.live }));
  }

  withdrawDiagnosis(id: string, diagnosisId: string): Observable<Encounter> {
    return this.write(this.http.post<ApiResponse<Encounter>>(`${this.base}/${id}/diagnoses/${diagnosisId}/withdraw`, {}, { context: this.live }));
  }

  sign(id: string): Observable<Encounter> {
    return this.write(this.http.post<ApiResponse<Encounter>>(`${this.base}/${id}/sign`, { confirmed: true }, { context: this.live }));
  }

  cancel(id: string, reason: string): Observable<Encounter> {
    return this.write(this.http.post<ApiResponse<Encounter>>(`${this.base}/${id}/cancel`, { reason }, { context: this.live }));
  }

  addendum(id: string, content: string): Observable<Encounter> {
    return this.write(this.http.post<ApiResponse<Encounter>>(`${this.base}/${id}/addenda`, { content }, { context: this.live }));
  }

  private write(request: Observable<ApiResponse<Encounter>>): Observable<Encounter> {
    return request.pipe(map((r) => r.data));
  }
}

/** The service's refusal code, such as NOTE_CHANGED, when there is one. */
export function refusalCode(e: unknown): string | undefined {
  return (e as { error?: { error?: { code?: string } } })?.error?.error?.code;
}
