import { HttpClient, HttpContext, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, map } from 'rxjs';
import { environment } from '../../../environments/environment';
import { LIVE_ONLY, SHOWS_OWN_ERRORS } from '../../core/http/api.interceptor';
import { ApiResponse } from '../../shared/models/api.models';
import { ClinicalOrder } from '../laboratory/laboratory.models';
import { ContrastRequest, Exam, Priority, Procedure, ProcedureRequest, Stage, WorklistRow } from './radiology.models';

/**
 * The radiology service's API, and the clinical service's order endpoint an
 * imaging order starts from. Every write is live only: a booking or a
 * signature replayed later could act on an exam that has since changed.
 */
@Injectable({ providedIn: 'root' })
export class RadiologyService {
  private readonly http = inject(HttpClient);
  private readonly base = `${environment.apiBase}/radiology`;
  private readonly context = new HttpContext().set(SHOWS_OWN_ERRORS, true);
  private readonly live = new HttpContext().set(SHOWS_OWN_ERRORS, true).set(LIVE_ONLY, true);

  // Catalogue

  procedures(activeOnly = false): Observable<Procedure[]> {
    return this.http
      .get<ApiResponse<Procedure[]>>(`${this.base}/procedures`, { params: new HttpParams().set('activeOnly', activeOnly), context: this.context })
      .pipe(map((r) => r.data));
  }

  createProcedure(request: ProcedureRequest): Observable<Procedure> {
    return this.http.post<ApiResponse<Procedure>>(`${this.base}/procedures`, request, { context: this.live }).pipe(map((r) => r.data));
  }

  updateProcedure(id: string, request: ProcedureRequest): Observable<Procedure> {
    return this.http.put<ApiResponse<Procedure>>(`${this.base}/procedures/${id}`, request, { context: this.live }).pipe(map((r) => r.data));
  }

  // Exams

  worklist(stage: Stage): Observable<WorklistRow[]> {
    return this.http
      .get<ApiResponse<WorklistRow[]>>(`${this.base}/worklist`, { params: new HttpParams().set('stage', stage), context: this.context })
      .pipe(map((r) => r.data));
  }

  exam(id: string): Observable<Exam> {
    return this.http.get<ApiResponse<Exam>>(`${this.base}/exams/${id}`, { context: this.context }).pipe(map((r) => r.data));
  }

  ofEncounter(encounterId: string): Observable<Exam[]> {
    return this.http
      .get<ApiResponse<Exam[]>>(`${this.base}/exams`, { params: new HttpParams().set('encounterId', encounterId), context: this.context })
      .pipe(map((r) => r.data));
  }

  ofPatient(patientId: string): Observable<Exam[]> {
    return this.http
      .get<ApiResponse<Exam[]>>(`${this.base}/exams`, { params: new HttpParams().set('patientId', patientId), context: this.context })
      .pipe(map((r) => r.data));
  }

  schedule(id: string, scheduledAt: string, room: string, stationAet: string | null): Observable<Exam> {
    return this.write(`exams/${id}/schedule`, { scheduledAt, room, stationAet });
  }

  resendWorklist(id: string): Observable<Exam> {
    return this.write(`exams/${id}/worklist`, {});
  }

  arrive(id: string): Observable<Exam> {
    return this.write(`exams/${id}/arrive`, { identityConfirmed: true });
  }

  start(id: string): Observable<Exam> {
    return this.write(`exams/${id}/start`, {});
  }

  recordContrast(id: string, request: ContrastRequest): Observable<Exam> {
    return this.write(`exams/${id}/contrast`, request);
  }

  complete(id: string): Observable<Exam> {
    return this.write(`exams/${id}/complete`, {});
  }

  checkImages(id: string): Observable<Exam> {
    return this.write(`exams/${id}/images/check`, {});
  }

  cancel(id: string, reason: string): Observable<Exam> {
    return this.write(`exams/${id}/cancel`, { reason });
  }

  saveDraft(id: string, findings: string | null, impression: string, version: number | null): Observable<Exam> {
    return this.http
      .put<ApiResponse<Exam>>(`${this.base}/exams/${id}/report`, { findings, impression, version }, { context: this.live })
      .pipe(map((r) => r.data));
  }

  sign(id: string, version: number): Observable<Exam> {
    return this.write(`exams/${id}/report/sign`, { version });
  }

  addendum(id: string, text: string): Observable<Exam> {
    return this.write(`exams/${id}/addenda`, { text });
  }

  review(id: string): Observable<Exam> {
    return this.write(`exams/${id}/review`, {});
  }

  // Ordering, through the clinical service

  clinicalOrders(encounterId: string): Observable<ClinicalOrder[]> {
    return this.http
      .get<ApiResponse<ClinicalOrder[]>>(`${environment.apiBase}/encounters/${encounterId}/orders`, { context: this.context })
      .pipe(map((r) => r.data));
  }

  placeOrder(encounterId: string, procedure: Procedure, priority: Priority, instructions: string | null): Observable<ClinicalOrder> {
    return this.http
      .post<ApiResponse<ClinicalOrder>>(`${environment.apiBase}/encounters/${encounterId}/orders`,
        { orderType: 'IMAGING', itemCode: procedure.code, itemName: procedure.name, priority, instructions }, { context: this.live })
      .pipe(map((r) => r.data));
  }

  private write(path: string, body: unknown): Observable<Exam> {
    return this.http.post<ApiResponse<Exam>>(`${this.base}/${path}`, body, { context: this.live }).pipe(map((r) => r.data));
  }
}
