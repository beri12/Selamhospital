import { HttpClient, HttpContext, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, map } from 'rxjs';
import { environment } from '../../../environments/environment';
import { LIVE_ONLY, SHOWS_OWN_ERRORS } from '../../core/http/api.interceptor';
import { ApiResponse } from '../../shared/models/api.models';
import {
  Analyser, AnalyserRequest, AnalyserRun, ClinicalOrder, LabOrder, LabTest, OrderReadings, Priority, ResultValue, ReviewRow, Stage, TestRequest, WorklistRow
} from './laboratory.models';

/**
 * The laboratory service's API, and the clinical service's order endpoint
 * that a laboratory order starts from. Every write is live only: a result or
 * a release replayed later could act on a specimen that has since changed.
 */
@Injectable({ providedIn: 'root' })
export class LaboratoryService {
  private readonly http = inject(HttpClient);
  private readonly base = `${environment.apiBase}/lab`;
  private readonly context = new HttpContext().set(SHOWS_OWN_ERRORS, true);
  private readonly live = new HttpContext().set(SHOWS_OWN_ERRORS, true).set(LIVE_ONLY, true);

  // Catalogue

  tests(activeOnly = false): Observable<LabTest[]> {
    return this.http
      .get<ApiResponse<LabTest[]>>(`${this.base}/tests`, { params: new HttpParams().set('activeOnly', activeOnly), context: this.context })
      .pipe(map((r) => r.data));
  }

  test(id: string): Observable<LabTest> {
    return this.http.get<ApiResponse<LabTest>>(`${this.base}/tests/${id}`, { context: this.context }).pipe(map((r) => r.data));
  }

  createTest(request: TestRequest): Observable<LabTest> {
    return this.http.post<ApiResponse<LabTest>>(`${this.base}/tests`, request, { context: this.live }).pipe(map((r) => r.data));
  }

  updateTest(id: string, request: TestRequest): Observable<LabTest> {
    return this.http.put<ApiResponse<LabTest>>(`${this.base}/tests/${id}`, request, { context: this.live }).pipe(map((r) => r.data));
  }

  // Analysers

  analysers(): Observable<Analyser[]> {
    return this.http.get<ApiResponse<Analyser[]>>(`${this.base}/analysers`, { context: this.context }).pipe(map((r) => r.data));
  }

  saveAnalyser(id: string | null, request: AnalyserRequest): Observable<Analyser> {
    const call = id
      ? this.http.put<ApiResponse<Analyser>>(`${this.base}/analysers/${id}`, request, { context: this.live })
      : this.http.post<ApiResponse<Analyser>>(`${this.base}/analysers`, request, { context: this.live });
    return call.pipe(map((r) => r.data));
  }

  analyserRuns(unmatchedOnly: boolean): Observable<AnalyserRun[]> {
    return this.http
      .get<ApiResponse<AnalyserRun[]>>(`${this.base}/analysers/runs`,
        { params: new HttpParams().set('unmatchedOnly', unmatchedOnly), context: this.context })
      .pipe(map((r) => r.data));
  }

  /** What analysers sent for the order's current specimen. */
  analyserReadings(orderId: string): Observable<OrderReadings> {
    return this.http
      .get<ApiResponse<OrderReadings>>(`${this.base}/orders/${orderId}/analyser-readings`, { context: this.context })
      .pipe(map((r) => r.data));
  }

  // Work

  worklist(stage: Stage): Observable<WorklistRow[]> {
    return this.http
      .get<ApiResponse<WorklistRow[]>>(`${this.base}/worklist`, { params: new HttpParams().set('stage', stage), context: this.context })
      .pipe(map((r) => r.data));
  }

  /** Released results of the signed-in doctor's own orders, not yet reviewed. */
  toReview(): Observable<ReviewRow[]> {
    return this.http.get<ApiResponse<ReviewRow[]>>(`${this.base}/orders/to-review`, { context: this.context }).pipe(map((r) => r.data));
  }

  order(id: string): Observable<LabOrder> {
    return this.http.get<ApiResponse<LabOrder>>(`${this.base}/orders/${id}`, { context: this.context }).pipe(map((r) => r.data));
  }

  ofEncounter(encounterId: string): Observable<LabOrder[]> {
    return this.http
      .get<ApiResponse<LabOrder[]>>(`${this.base}/orders`, { params: new HttpParams().set('encounterId', encounterId), context: this.context })
      .pipe(map((r) => r.data));
  }

  collect(id: string): Observable<LabOrder> {
    return this.write(`orders/${id}/collect`, {});
  }

  receive(barcode: string): Observable<LabOrder> {
    return this.write('specimens/receive', { barcode });
  }

  rejectSpecimen(id: string, reason: string): Observable<LabOrder> {
    return this.write(`orders/${id}/reject-specimen`, { reason });
  }

  enterResults(id: string, results: ResultValue[], replacesEntryId: string | null, amendmentReason: string | null): Observable<LabOrder> {
    return this.write(`orders/${id}/results`, { results, replacesEntryId, amendmentReason });
  }

  criticalCall(id: string, calledTo: string): Observable<LabOrder> {
    return this.write(`orders/${id}/critical-call`, { calledTo, readBack: true });
  }

  verify(id: string): Observable<LabOrder> {
    return this.write(`orders/${id}/verify`, {});
  }

  review(id: string): Observable<LabOrder> {
    return this.write(`orders/${id}/review`, {});
  }

  // Ordering, through the clinical service

  clinicalOrders(encounterId: string): Observable<ClinicalOrder[]> {
    return this.http
      .get<ApiResponse<ClinicalOrder[]>>(`${environment.apiBase}/encounters/${encounterId}/orders`, { context: this.context })
      .pipe(map((r) => r.data));
  }

  placeOrder(encounterId: string, test: LabTest, priority: Priority, instructions: string | null): Observable<ClinicalOrder> {
    return this.http
      .post<ApiResponse<ClinicalOrder>>(`${environment.apiBase}/encounters/${encounterId}/orders`,
        { orderType: 'LABORATORY', itemCode: test.code, itemName: test.name, priority, instructions }, { context: this.live })
      .pipe(map((r) => r.data));
  }

  private write(path: string, body: unknown): Observable<LabOrder> {
    return this.http.post<ApiResponse<LabOrder>>(`${this.base}/${path}`, body, { context: this.live }).pipe(map((r) => r.data));
  }
}
