import { HttpClient, HttpContext, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, map } from 'rxjs';
import { environment } from '../../../environments/environment';
import { LIVE_ONLY, SHOWS_OWN_ERRORS } from '../../core/http/api.interceptor';
import { ApiResponse } from '../../shared/models/api.models';
import { Colleague, Conversation, Message, NewTask, Task, TaskEvent, TaskView } from './collaboration.models';

/** Messages and tasks. Nothing is queued offline: a message sent an hour late could be acted on as if it were new. */
@Injectable({ providedIn: 'root' })
export class CollaborationService {
  private readonly http = inject(HttpClient);
  private readonly api = environment.apiBase;
  private readonly conversationsUrl = `${this.api}/messages/conversations`;
  private readonly context = new HttpContext().set(SHOWS_OWN_ERRORS, true).set(LIVE_ONLY, true);

  colleagues(): Observable<Colleague[]> { return this.get(`${this.api}/colleagues`); }

  conversations(): Observable<Conversation[]> { return this.get(this.conversationsUrl); }
  conversation(id: string): Observable<Conversation> { return this.get(`${this.conversationsUrl}/${id}`); }

  /** Fifty at a time, oldest first: the newest, or those before or after a message's number. */
  messages(id: string, at: { before?: number; after?: number } = {}): Observable<Message[]> {
    return this.get(`${this.conversationsUrl}/${id}/messages`, at);
  }

  start(r: { participantIds: string[]; subject?: string; body: string; patientId?: string }): Observable<Conversation> {
    return this.post(this.conversationsUrl, r);
  }
  send(id: string, body: string, patientId?: string): Observable<Message> {
    return this.post(`${this.conversationsUrl}/${id}/messages`, { body, patientId });
  }
  read(id: string, upTo: number): Observable<void> { return this.post(`${this.conversationsUrl}/${id}/read`, { upTo }); }

  tasks(view: TaskView): Observable<Task[]> { return this.get(`${this.api}/tasks`, { view }); }
  task(id: string): Observable<{ task: Task; history: TaskEvent[] }> { return this.get(`${this.api}/tasks/${id}`); }
  create(task: NewTask): Observable<Task> { return this.post(`${this.api}/tasks`, task); }
  take(id: string): Observable<Task> { return this.post(`${this.api}/tasks/${id}/take`, {}); }
  handOver(id: string, to: { assigneeId?: string; assigneeRole?: string }, note?: string): Observable<Task> {
    return this.post(`${this.api}/tasks/${id}/assign`, { ...to, note });
  }
  complete(id: string, note?: string): Observable<Task> { return this.post(`${this.api}/tasks/${id}/complete`, { note }); }
  cancel(id: string, reason: string): Observable<Task> { return this.post(`${this.api}/tasks/${id}/cancel`, { reason }); }

  private get<T>(url: string, query: Record<string, string | number> = {}): Observable<T> {
    return this.http.get<ApiResponse<T>>(url, { params: new HttpParams({ fromObject: query }), context: this.context })
      .pipe(map((r) => r.data));
  }

  private post<T>(url: string, body: unknown): Observable<T> {
    return this.http.post<ApiResponse<T>>(url, body, { context: this.context }).pipe(map((r) => r.data));
  }
}
