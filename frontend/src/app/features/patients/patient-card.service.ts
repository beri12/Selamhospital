import { HttpClient, HttpContext, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, map } from 'rxjs';
import { environment } from '../../../environments/environment';
import { SHOWS_OWN_ERRORS } from '../../core/http/api.interceptor';
import { ApiResponse } from '../../shared/models/api.models';
import { CardIssue, CardIssueReason, CardLookup, PatientCard } from './card.models';

/** Card printing and card lookup. The screens show refusals themselves, next to what was refused. */
@Injectable({ providedIn: 'root' })
export class PatientCardService {
  private readonly http = inject(HttpClient);
  private readonly base = `${environment.apiBase}/patients`;
  private readonly context = new HttpContext().set(SHOWS_OWN_ERRORS, true);

  lookup(identifier: string): Observable<CardLookup> {
    const params = new HttpParams().set('identifier', identifier);
    return this.http
      .get<ApiResponse<CardLookup>>(`${this.base}/lookup`, { params, context: this.context })
      .pipe(map((r) => r.data));
  }

  issue(patientId: string, reason: CardIssueReason): Observable<PatientCard> {
    return this.http
      .post<ApiResponse<PatientCard>>(`${this.base}/${patientId}/cards`, { reason }, { context: this.context })
      .pipe(map((r) => r.data));
  }

  history(patientId: string): Observable<CardIssue[]> {
    return this.http
      .get<ApiResponse<CardIssue[]>>(`${this.base}/${patientId}/cards`, { context: this.context })
      .pipe(map((r) => r.data));
  }
}
