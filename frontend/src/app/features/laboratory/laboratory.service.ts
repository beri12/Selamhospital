import { HttpClient, HttpContext, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, map } from 'rxjs';
import { AuthService } from '../../core/auth/auth.service';
import { environment } from '../../../environments/environment';
import { LIVE_ONLY, SHOWS_OWN_ERRORS } from '../../core/http/api.interceptor';
import { ApiResponse } from '../../shared/models/api.models';
import {
  Analyser, AnalyserRequest, AnalyserRun, ClinicalOrder, CollectedSpecimen, CollectionLists, IdentityCheck, LabOrder, LabTest, OrderReadings, Priority,
  ProblemReason, ResultValue, ReviewRow, SpecimenCondition, Stage, StarterTest, TestHit, TestRequest, TestSearchResult, TubeLabel, WorklistRow
} from './laboratory.models';

/**
 * The laboratory service's API, and the clinical service's order endpoint
 * that a laboratory order starts from. Every write is live only: a result or
 * a release replayed later could act on a specimen that has since changed.
 */
@Injectable({ providedIn: 'root' })
export class LaboratoryService {
  private readonly http = inject(HttpClient);
  private readonly auth = inject(AuthService);
  private recent: { user: string | undefined; words: string[] } = { user: undefined, words: [] };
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

  /** With no words and no department: this person's favourites and the tests they order most. */
  searchTests(q: string, department: string | null): Observable<TestSearchResult> {
    let params = new HttpParams().set('q', q);
    if (department) params = params.set('department', department);
    return this.http.get<ApiResponse<TestSearchResult>>(`${this.base}/tests/search`, { params, context: this.context }).pipe(map((r) => r.data));
  }

  favourite(id: string, on: boolean): Observable<void> {
    const url = `${this.base}/tests/${id}/favourite`;
    return on ? this.http.put<void>(url, null, { context: this.live }) : this.http.delete<void>(url, { context: this.live });
  }

  starterTests(): Observable<StarterTest[]> {
    return this.http.get<ApiResponse<StarterTest[]>>(`${this.base}/tests/starter`, { context: this.context }).pipe(map((r) => r.data));
  }

  addStarterTests(codes: string[]): Observable<LabTest[]> {
    return this.http.post<ApiResponse<LabTest[]>>(`${this.base}/tests/starter`, { codes }, { context: this.live }).pipe(map((r) => r.data));
  }

  /** Words this person searched for lately. Kept in memory only, and dropped when someone else signs in. */
  recentSearches(): string[] {
    return this.recent.user === this.auth.currentUser()?.userId ? this.recent.words : [];
  }

  rememberSearch(words: string): void {
    const kept = this.recentSearches().filter((w) => w.toLowerCase() !== words.toLowerCase());
    this.recent = { user: this.auth.currentUser()?.userId, words: [words, ...kept].slice(0, 6) };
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

  // Collection

  collection(): Observable<CollectionLists> {
    return this.http.get<ApiResponse<CollectionLists>>(`${this.base}/collection`, { context: this.context }).pipe(map((r) => r.data));
  }

  /** Specimens of one patient, after the identity check: all are recorded, or none. */
  collect(patientId: string, orderIds: string[], identity: IdentityCheck): Observable<CollectedSpecimen[]> {
    return this.http
      .post<ApiResponse<CollectedSpecimen[]>>(`${this.base}/collection`, { patientId, orderIds, identity }, { context: this.live })
      .pipe(map((r) => r.data));
  }

  collectionProblem(orderIds: string[], reason: ProblemReason, note: string | null): Observable<void> {
    return this.http
      .post<ApiResponse<void>>(`${this.base}/collection/problems`, { orderIds, reason, note }, { context: this.live })
      .pipe(map(() => undefined));
  }

  /** What to print on tubes. A label printed before needs a reason. */
  labels(sampleIds: string[], reason: string | null): Observable<TubeLabel[]> {
    return this.http
      .post<ApiResponse<TubeLabel[]>>(`${this.base}/labels`, { sampleIds, reason }, { context: this.live })
      .pipe(map((r) => r.data));
  }

  receive(barcode: string, condition: SpecimenCondition, conditionNote: string | null): Observable<LabOrder> {
    return this.write('specimens/receive', { barcode, condition, conditionNote });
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

  /** One request for several tests: all are ordered, or none. */
  placeOrders(encounterId: string, tests: TestHit[], priority: Priority, clinicalIndication: string | null,
              instructions: string | null): Observable<ClinicalOrder[]> {
    return this.http
      .post<ApiResponse<ClinicalOrder[]>>(`${environment.apiBase}/encounters/${encounterId}/orders/laboratory`,
        { testCodes: tests.map((t) => t.code), priority, clinicalIndication, instructions }, { context: this.live })
      .pipe(map((r) => r.data));
  }

  private write(path: string, body: unknown): Observable<LabOrder> {
    return this.http.post<ApiResponse<LabOrder>>(`${this.base}/${path}`, body, { context: this.live }).pipe(map((r) => r.data));
  }
}
