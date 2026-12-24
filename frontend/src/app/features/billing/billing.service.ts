import { HttpClient, HttpContext, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, map } from 'rxjs';
import { environment } from '../../../environments/environment';
import { LIVE_ONLY, SHOWS_OWN_ERRORS } from '../../core/http/api.interceptor';
import { ApiResponse } from '../../shared/models/api.models';
import { Invoice, InvoiceSummary, PaymentRequest, PricedService, Receipt, Shift } from './billing.models';

/**
 * The billing service's API. Every write is live only: a payment or a shift
 * close replayed later from an offline queue could take money twice or close
 * a drawer on the wrong count.
 */
@Injectable({ providedIn: 'root' })
export class BillingService {
  private readonly http = inject(HttpClient);
  private readonly base = `${environment.apiBase}/billing`;
  private readonly context = new HttpContext().set(SHOWS_OWN_ERRORS, true);
  private readonly live = new HttpContext().set(SHOWS_OWN_ERRORS, true).set(LIVE_ONLY, true);

  services(): Observable<PricedService[]> {
    return this.get('/services');
  }

  /** status: OPEN, UNPAID (issued and part paid), PAID, or none for all. */
  invoices(status?: string, patientId?: string): Observable<InvoiceSummary[]> {
    let params = new HttpParams();
    if (status) params = params.set('status', status);
    if (patientId) params = params.set('patientId', patientId);
    return this.http.get<ApiResponse<InvoiceSummary[]>>(`${this.base}/invoices`, { params, context: this.context }).pipe(map((r) => r.data));
  }

  invoice(id: string): Observable<Invoice> {
    return this.get(`/invoices/${id}`);
  }

  openInvoice(patientId: string, encounterId?: string): Observable<Invoice> {
    return this.post('/invoices', { patientId, encounterId: encounterId ?? null });
  }

  addCharge(invoiceId: string, serviceCode: string, quantity: number): Observable<Invoice> {
    return this.post(`/invoices/${invoiceId}/charges`, { serviceCode, quantity });
  }

  issue(invoiceId: string): Observable<Invoice> {
    return this.post(`/invoices/${invoiceId}/issue`, {});
  }

  /** Releases the invoice's medicines before payment; needs billing.approve and a reason. */
  defer(invoiceId: string, reason: string): Observable<Invoice> {
    return this.post(`/invoices/${invoiceId}/defer`, { reason });
  }

  pay(invoiceId: string, request: PaymentRequest): Observable<Receipt> {
    return this.post(`/invoices/${invoiceId}/payments`, request);
  }

  receipt(paymentId: string): Observable<Receipt> {
    return this.get(`/payments/${paymentId}/receipt`);
  }

  currentShift(): Observable<Shift | null> {
    return this.get('/shifts/current');
  }

  openShift(counterName: string, openingFloat: number): Observable<Shift> {
    return this.post('/shifts', { counterName, openingFloat });
  }

  closeShift(id: string, countedCash: number, note: string | null): Observable<Shift> {
    return this.post(`/shifts/${id}/close`, { countedCash, note });
  }

  private get<T>(path: string): Observable<T> {
    return this.http.get<ApiResponse<T>>(`${this.base}${path}`, { context: this.context }).pipe(map((r) => r.data));
  }

  private post<T>(path: string, body: unknown): Observable<T> {
    return this.http.post<ApiResponse<T>>(`${this.base}${path}`, body, { context: this.live }).pipe(map((r) => r.data));
  }
}
