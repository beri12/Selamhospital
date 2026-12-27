import { HttpClient, HttpContext, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, map } from 'rxjs';
import { environment } from '../../../environments/environment';
import { LIVE_ONLY, SHOWS_OWN_ERRORS } from '../../core/http/api.interceptor';
import { ApiResponse } from '../../shared/models/api.models';
import { NewGoal, NewStep, Plan, PlanSummary, StartPlan } from './plan.models';

/** The clinical service's treatment plans. Changes are live only: one replayed later could contradict the plan as it then stands. */
@Injectable({ providedIn: 'root' })
export class PlanService {
  private readonly http = inject(HttpClient);
  private readonly base = `${environment.apiBase}/treatment-plans`;
  private readonly context = new HttpContext().set(SHOWS_OWN_ERRORS, true);
  private readonly live = new HttpContext().set(SHOWS_OWN_ERRORS, true).set(LIVE_ONLY, true);

  /** The active plans the signed-in doctor leads, the earliest review first. */
  mine(): Observable<PlanSummary[]> {
    return this.http.get<ApiResponse<PlanSummary[]>>(`${this.base}/mine`, { context: this.context }).pipe(map((r) => r.data));
  }

  ofPatient(patientId: string): Observable<PlanSummary[]> {
    return this.http.get<ApiResponse<PlanSummary[]>>(this.base, { params: new HttpParams().set('patientId', patientId), context: this.context })
      .pipe(map((r) => r.data));
  }

  get(id: string): Observable<Plan> {
    return this.http.get<ApiResponse<Plan>>(`${this.base}/${id}`, { context: this.context }).pipe(map((r) => r.data));
  }

  start(request: StartPlan): Observable<Plan> { return this.post('', request); }
  addGoal(id: string, goal: NewGoal): Observable<Plan> { return this.post(`/${id}/goals`, goal); }
  addStep(id: string, step: NewStep): Observable<Plan> { return this.post(`/${id}/steps`, step); }
  progress(id: string, note: string): Observable<Plan> { return this.post(`/${id}/progress`, { note }); }
  review(id: string, note: string, nextReviewOn: string): Observable<Plan> { return this.post(`/${id}/review`, { note, nextReviewOn }); }
  takeOver(id: string, note: string): Observable<Plan> { return this.post(`/${id}/take-over`, { note }); }
  close(id: string, result: 'COMPLETED' | 'STOPPED', outcome: string): Observable<Plan> { return this.post(`/${id}/close`, { result, outcome }); }

  settleGoal(id: string, goalId: string, result: string, note?: string): Observable<Plan> {
    return this.post(`/${id}/goals/${goalId}/settle`, { result, note });
  }

  settleStep(id: string, stepId: string, result: string, note?: string): Observable<Plan> {
    return this.post(`/${id}/steps/${stepId}/settle`, { result, note });
  }

  private post(path: string, body: unknown): Observable<Plan> {
    return this.http.post<ApiResponse<Plan>>(this.base + path, body, { context: this.live }).pipe(map((r) => r.data));
  }
}
