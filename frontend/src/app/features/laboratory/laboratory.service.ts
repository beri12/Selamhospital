import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, map } from 'rxjs';
import { environment } from '../../../environments/environment';
import { ApiResponse } from '../../shared/models/api.models';

export interface WorklistRow {
  sampleId: string;
  barcode: string;
  patientName: string;
  mrn: string;
  panelName: string;
  status: string;
  minutesSinceCollection: number;
}

export interface ResultView {
  id: string;
  analyteCode: string;
  analyteName: string;
  value?: number;
  textValue?: string;
  unit?: string;
  abnormalFlag?: string;
  status: string;
}

@Injectable({ providedIn: 'root' })
export class LaboratoryService {
  private readonly http = inject(HttpClient);
  private readonly base = `${environment.apiBase}/lab`;

  worklist(stage: string): Observable<WorklistRow[]> {
    return this.http
      .get<ApiResponse<WorklistRow[]>>(`${this.base}/worklist`, { params: { stage } })
      .pipe(map((r) => r.data));
  }

  collect(barcode: string): Observable<string> {
    return this.http
      .post<ApiResponse<string>>(`${this.base}/samples/collect`, { barcode })
      .pipe(map((r) => r.data));
  }

  results(labOrderId: string): Observable<ResultView[]> {
    return this.http
      .get<ApiResponse<ResultView[]>>(`${this.base}/orders/${labOrderId}/results`)
      .pipe(map((r) => r.data));
  }

  /** A panic value needs the call recorded before this will succeed. */
  verify(resultId: string): Observable<ResultView> {
    return this.http
      .post<ApiResponse<ResultView>>(`${this.base}/results/${resultId}/verify`, {})
      .pipe(map((r) => r.data));
  }

  recordCriticalCall(resultId: string, calledTo: string): Observable<ResultView> {
    return this.http
      .post<ApiResponse<ResultView>>(`${this.base}/results/${resultId}/critical-call`, { calledTo })
      .pipe(map((r) => r.data));
  }
}
