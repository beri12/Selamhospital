import { HttpClient, HttpContext, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, map, of } from 'rxjs';
import { environment } from '../../../environments/environment';
import { LIVE_ONLY, SHOWS_OWN_ERRORS } from '../../core/http/api.interceptor';
import { ApiResponse } from '../../shared/models/api.models';
import {
  Appointment, AppointmentType, Board, Clinic, CreateSchedule, DayView, Doctor, PatientSummary, Schedule, Ticket,
} from './appointment.models';

/** The appointment service's API. Screens show refusals themselves, next to what was refused. */
@Injectable({ providedIn: 'root' })
export class AppointmentService {
  private readonly http = inject(HttpClient);
  private readonly api = environment.apiBase;
  private readonly context = new HttpContext().set(SHOWS_OWN_ERRORS, true);
  private readonly live = new HttpContext().set(SHOWS_OWN_ERRORS, true).set(LIVE_ONLY, true);

  private get<T>(path: string, params?: HttpParams): Observable<T> {
    return this.http.get<ApiResponse<T>>(`${this.api}${path}`, { params, context: this.context }).pipe(map((r) => r.data));
  }

  private post<T>(path: string, body: unknown = {}): Observable<T> {
    return this.http.post<ApiResponse<T>>(`${this.api}${path}`, body, { context: this.live }).pipe(map((r) => r.data));
  }

  doctors(): Observable<Doctor[]> { return this.get('/doctors'); }
  clinics(): Observable<Clinic[]> { return this.get('/clinics'); }

  schedules(): Observable<Schedule[]> { return this.get('/schedules'); }
  createSchedule(request: CreateSchedule): Observable<Schedule> { return this.post('/schedules', request); }
  endSchedule(id: string, lastDay: string): Observable<Schedule> { return this.post(`/schedules/${id}/end`, { lastDay }); }

  day(doctorId: string, date: string): Observable<DayView> {
    return this.get(`/doctors/${doctorId}/day`, new HttpParams().set('date', date));
  }

  appointments(date: string, doctorId?: string): Observable<Appointment[]> {
    let params = new HttpParams().set('date', date);
    if (doctorId) params = params.set('doctorId', doctorId);
    return this.get('/appointments', params);
  }

  /** The signed-in doctor's own list. */
  mine(date: string): Observable<Appointment[]> {
    return this.get('/appointments/mine', new HttpParams().set('date', date));
  }

  ofPatient(patientId: string): Observable<Appointment[]> {
    return this.get('/appointments', new HttpParams().set('patientId', patientId));
  }

  book(patientId: string, doctorId: string, start: string, type: AppointmentType, reason?: string): Observable<Appointment> {
    return this.post('/appointments', { patientId, doctorId, start, type, reason: reason || null });
  }

  reschedule(id: string, start: string, doctorId?: string): Observable<Appointment> {
    return this.post(`/appointments/${id}/reschedule`, { start, doctorId: doctorId || null });
  }

  cancel(id: string, reason: string): Observable<Appointment> { return this.post(`/appointments/${id}/cancel`, { reason }); }
  noShow(id: string): Observable<Appointment> { return this.post(`/appointments/${id}/no-show`); }
  checkIn(id: string): Observable<Appointment> { return this.post(`/appointments/${id}/check-in`); }

  board(clinicId: string): Observable<Board> { return this.get(`/clinics/${clinicId}/queue`); }
  walkIn(clinicId: string, patientId: string): Observable<Ticket> { return this.post(`/clinics/${clinicId}/queue`, { patientId }); }
  callNext(clinicId: string, room?: string): Observable<Ticket> {
    return this.post(`/clinics/${clinicId}/queue/call-next`, { room: room || null });
  }
  call(ticketId: string, room?: string): Observable<Ticket> { return this.post(`/tickets/${ticketId}/call`, { room: room || null }); }
  start(ticketId: string): Observable<Ticket> { return this.post(`/tickets/${ticketId}/start`); }
  complete(ticketId: string): Observable<Ticket> { return this.post(`/tickets/${ticketId}/complete`); }
  abandon(ticketId: string): Observable<Ticket> { return this.post(`/tickets/${ticketId}/abandon`); }

  /** Names for a list of patients, from the patient service, which applies its own branch rules. */
  patients(ids: string[]): Observable<Map<string, PatientSummary>> {
    const unique = [...new Set(ids)];
    if (unique.length === 0) return of(new Map());
    return this.http
      .post<ApiResponse<PatientSummary[]>>(`${this.api}/patients/summaries`, { ids: unique.slice(0, 200) }, { context: this.live })
      .pipe(map((r) => new Map(r.data.map((p) => [p.id, p]))));
  }
}

/** The service's refusal sentence, or a plain one when the service could not be reached. */
export function refusal(e: unknown): string {
  const err = e as { status?: number; error?: { error?: { message?: string }; message?: string } };
  return err?.error?.error?.message ?? (err?.status === 0 ? 'The service could not be reached. Check the connection and try again.' : 'That did not work. Try again.');
}
