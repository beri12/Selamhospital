import { HttpClient, HttpContext, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, map } from 'rxjs';
import { environment } from '../../../environments/environment';
import { LIVE_ONLY, SHOWS_OWN_ERRORS } from '../../core/http/api.interceptor';
import { ApiResponse } from '../../shared/models/api.models';
import {
  MedicationOrder, MedicationRequest, Medicine, MedicineRequest, Prescription, QueueEntry, StockLine
} from './pharmacy.models';

/**
 * The pharmacy service's API, and the clinical service's order endpoint a
 * prescription starts from. Every write is live only: a dispense replayed
 * later could give out stock that has since gone.
 */
@Injectable({ providedIn: 'root' })
export class PharmacyService {
  private readonly http = inject(HttpClient);
  private readonly base = `${environment.apiBase}/pharmacy`;
  private readonly context = new HttpContext().set(SHOWS_OWN_ERRORS, true);
  private readonly live = new HttpContext().set(SHOWS_OWN_ERRORS, true).set(LIVE_ONLY, true);

  // Formulary

  medicines(activeOnly = false): Observable<Medicine[]> {
    return this.http
      .get<ApiResponse<Medicine[]>>(`${this.base}/medicines`, { params: new HttpParams().set('activeOnly', activeOnly), context: this.context })
      .pipe(map((r) => r.data));
  }

  createMedicine(request: MedicineRequest): Observable<Medicine> {
    return this.http.post<ApiResponse<Medicine>>(`${this.base}/medicines`, request, { context: this.live }).pipe(map((r) => r.data));
  }

  updateMedicine(id: string, request: MedicineRequest): Observable<Medicine> {
    return this.http.put<ApiResponse<Medicine>>(`${this.base}/medicines/${id}`, request, { context: this.live }).pipe(map((r) => r.data));
  }

  // Stock

  stock(): Observable<StockLine[]> {
    return this.http.get<ApiResponse<StockLine[]>>(`${this.base}/stock`, { context: this.context }).pipe(map((r) => r.data));
  }

  receive(medicineId: string, batchNumber: string, expiryDate: string, quantity: number, unitCost: number | null): Observable<StockLine> {
    return this.http
      .post<ApiResponse<StockLine>>(`${this.base}/stock/receipts`, { medicineId, batchNumber, expiryDate, quantity, unitCost }, { context: this.live })
      .pipe(map((r) => r.data));
  }

  adjust(stockId: string, change: number, reason: string): Observable<StockLine> {
    return this.http
      .post<ApiResponse<StockLine>>(`${this.base}/stock/${stockId}/adjustments`, { change, reason }, { context: this.live })
      .pipe(map((r) => r.data));
  }

  recall(batchId: string, reason: string): Observable<void> {
    return this.http
      .post<ApiResponse<null>>(`${this.base}/batches/${batchId}/recall`, { reason }, { context: this.live })
      .pipe(map(() => undefined));
  }

  // Dispensing

  queue(open = true): Observable<QueueEntry[]> {
    return this.http
      .get<ApiResponse<QueueEntry[]>>(`${this.base}/prescriptions`, { params: new HttpParams().set('open', open), context: this.context })
      .pipe(map((r) => r.data));
  }

  prescription(id: string): Observable<Prescription> {
    return this.http.get<ApiResponse<Prescription>>(`${this.base}/prescriptions/${id}`, { context: this.context }).pipe(map((r) => r.data));
  }

  ofEncounter(encounterId: string): Observable<Prescription | null> {
    return this.http
      .get<ApiResponse<Prescription | null>>(`${this.base}/prescriptions/by-encounter/${encounterId}`, { context: this.context })
      .pipe(map((r) => r.data));
  }

  verify(id: string, itemId: string): Observable<Prescription> {
    return this.write(`${id}/items/${itemId}/verify`, {});
  }

  reject(id: string, itemId: string, reason: string): Observable<Prescription> {
    return this.write(`${id}/items/${itemId}/reject`, { reason });
  }

  dispense(id: string, lines: { itemId: string; quantity: number }[], counselled: boolean): Observable<Prescription> {
    return this.write(`${id}/dispense`, { lines, counselled });
  }

  // Prescribing, through the clinical service

  medicationOrders(encounterId: string): Observable<MedicationOrder[]> {
    return this.http
      .get<ApiResponse<MedicationOrder[]>>(`${environment.apiBase}/encounters/${encounterId}/orders`, { context: this.context })
      .pipe(map((r) => r.data.filter((o) => o.orderType === 'MEDICATION')));
  }

  prescribe(encounterId: string, request: MedicationRequest): Observable<MedicationOrder> {
    return this.http
      .post<ApiResponse<MedicationOrder>>(`${environment.apiBase}/encounters/${encounterId}/orders`,
        { orderType: 'MEDICATION', ...request }, { context: this.live })
      .pipe(map((r) => r.data));
  }

  private write(path: string, body: unknown): Observable<Prescription> {
    return this.http
      .post<ApiResponse<Prescription>>(`${this.base}/prescriptions/${path}`, body, { context: this.live })
      .pipe(map((r) => r.data));
  }
}
