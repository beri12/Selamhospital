import { HttpClient, HttpRequest } from '@angular/common/http';
import { Injectable, computed, inject, signal } from '@angular/core';
import { SyncState } from '../shared/models/api.models';

interface QueuedWrite {
  id: string;
  method: string;
  url: string;
  body: unknown;
  queuedAt: string;
  attempts: number;
}

const STORAGE_KEY = 'selam.sync.queue';

/**
 * The offline write queue.
 *
 * Order is preserved, because a registration has to reach the server before the
 * encounter that refers to it. Each entry keeps the idempotency key it was
 * created with, so a replay cannot create a second record or take a second
 * payment.
 */
@Injectable({ providedIn: 'root' })
export class SyncQueueService {
  private readonly http = inject(HttpClient);
  private readonly queue = signal<QueuedWrite[]>(this.restore());
  private readonly failed = signal<QueuedWrite[]>([]);
  private draining = false;

  readonly pendingCount = computed(() => this.queue().length);
  readonly failedCount = computed(() => this.failed().length);

  readonly state = computed<SyncState>(() => {
    if (this.failed().length > 0) return 'FAILED';
    if (this.draining && this.queue().length > 0) return 'SYNCING';
    if (this.queue().length > 0) return 'LOCAL';
    return 'SYNCED';
  });

  constructor() {
    window.addEventListener('online', () => void this.drain());
  }

  enqueue(request: HttpRequest<unknown>): void {
    const entry: QueuedWrite = {
      id: request.headers.get('Idempotency-Key') ?? crypto.randomUUID(),
      method: request.method,
      url: request.urlWithParams,
      body: request.body,
      queuedAt: new Date().toISOString(),
      attempts: 0
    };
    this.queue.update((q) => [...q, entry]);
    this.persist();
  }

  /** Sends one at a time, in order, and stops at the first failure. */
  async drain(): Promise<void> {
    if (this.draining || !navigator.onLine) return;
    this.draining = true;

    try {
      while (this.queue().length > 0) {
        const [next, ...rest] = this.queue();
        try {
          await this.send(next);
          this.queue.set(rest);
          this.persist();
        } catch {
          next.attempts += 1;
          if (next.attempts >= 5) {
            this.failed.update((f) => [...f, next]);
            this.queue.set(rest);
            this.persist();
          }
          break;
        }
      }
    } finally {
      this.draining = false;
    }
  }

  private send(entry: QueuedWrite): Promise<unknown> {
    const headers = { 'Idempotency-Key': entry.id };
    const call =
      entry.method === 'POST'
        ? this.http.post(entry.url, entry.body, { headers })
        : this.http.patch(entry.url, entry.body, { headers });
    return new Promise((resolve, reject) => call.subscribe({ next: resolve, error: reject }));
  }

  private persist(): void {
    localStorage.setItem(STORAGE_KEY, JSON.stringify(this.queue()));
  }

  private restore(): QueuedWrite[] {
    try {
      return JSON.parse(localStorage.getItem(STORAGE_KEY) ?? '[]') as QueuedWrite[];
    } catch {
      return [];
    }
  }
}
