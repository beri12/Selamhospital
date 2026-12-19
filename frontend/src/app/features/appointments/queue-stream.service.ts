import { Injectable, NgZone, inject } from '@angular/core';
import { Observable, firstValueFrom } from 'rxjs';
import { environment } from '../../../environments/environment';
import { AuthService } from '../../core/auth/auth.service';

/**
 * The live queue signal for one clinic. The service sends "something changed"
 * (never patient data); the screen then reloads the board through the normal
 * API, which applies every access rule again.
 *
 * EventSource cannot send an Authorization header, so this reads the stream
 * with fetch. It reconnects with a growing delay, renews the access token on a
 * 401, and stops when the subscriber unsubscribes.
 */
@Injectable({ providedIn: 'root' })
export class QueueStreamService {
  private readonly auth = inject(AuthService);
  private readonly zone = inject(NgZone);

  /** Emits 'ready' on each (re)connection and 'changed' when the queue moves; 'down' while disconnected. */
  watch(clinicId: string): Observable<'ready' | 'changed' | 'down'> {
    return new Observable((subscriber) => {
      let stopped = false;
      let controller: AbortController | null = null;
      let retry: ReturnType<typeof setTimeout> | null = null;
      let failures = 0;

      const emit = (v: 'ready' | 'changed' | 'down') => this.zone.run(() => subscriber.next(v));

      const connect = async (): Promise<void> => {
        controller = new AbortController();
        try {
          let response = await this.open(clinicId, controller.signal);
          if (response.status === 401) {
            await firstValueFrom(this.auth.refresh());
            response = await this.open(clinicId, controller.signal);
          }
          if (!response.ok || !response.body) throw new Error(`stream ${response.status}`);
          const reader = response.body.getReader();
          const decoder = new TextDecoder();
          let buffer = '';
          for (;;) {
            const { value, done } = await reader.read();
            if (done) break;
            buffer += decoder.decode(value, { stream: true });
            let end: number;
            while ((end = buffer.search(/\r?\n\r?\n/)) >= 0) {
              const block = buffer.slice(0, end);
              buffer = buffer.slice(end).replace(/^\r?\n\r?\n/, '');
              const name = block.split(/\r?\n/).find((l) => l.startsWith('event:'))?.slice(6).trim();
              if (name === 'ready') { failures = 0; emit('ready'); }
              else if (name === 'queue') emit('changed');
            }
          }
        } catch {
          // Fall through to reconnect, unless the screen has gone.
        }
        if (stopped) return;
        emit('down');
        failures++;
        retry = setTimeout(() => void connect(), Math.min(30_000, 1000 * 2 ** Math.min(failures, 5)));
      };

      void connect();
      return () => {
        stopped = true;
        if (retry) clearTimeout(retry);
        controller?.abort();
      };
    });
  }

  private open(clinicId: string, signal: AbortSignal): Promise<Response> {
    const headers: Record<string, string> = { Accept: 'text/event-stream' };
    const token = this.auth.token;
    if (token) headers['Authorization'] = `Bearer ${token}`;
    return fetch(`${environment.apiBase}/clinics/${clinicId}/queue/stream`, { headers, signal, cache: 'no-store' });
  }
}
