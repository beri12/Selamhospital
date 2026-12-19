import { Injectable, signal } from '@angular/core';

export type NoticeTone = 'info' | 'success' | 'warn' | 'error' | 'clinical';

export interface Notice {
  id: string;
  tone: NoticeTone;
  message: string;
  /** A clinical alert is acknowledged, never dismissed on a timer. */
  requiresAcknowledgement: boolean;
}

@Injectable({ providedIn: 'root' })
export class NotificationService {
  private readonly notices = signal<Notice[]>([]);
  readonly current = this.notices.asReadonly();

  info(message: string): void { this.push('info', message, false, 6000); }
  success(message: string): void { this.push('success', message, false, 6000); }
  warn(message: string): void { this.push('warn', message, false, 10000); }
  error(message: string): void { this.push('error', message, false, 12000); }

  /** Panic results, allergy blocks and escalations. These stay until acknowledged. */
  clinical(message: string): void { this.push('clinical', message, true); }

  acknowledge(id: string): void {
    this.notices.update((list) => list.filter((n) => n.id !== id));
  }

  private push(tone: NoticeTone, message: string, requiresAcknowledgement: boolean, autoDismissMs?: number): void {
    const notice: Notice = { id: crypto.randomUUID(), tone, message, requiresAcknowledgement };
    this.notices.update((list) => [...list, notice]);
    if (autoDismissMs && !requiresAcknowledgement) {
      setTimeout(() => this.acknowledge(notice.id), autoDismissMs);
    }
  }
}
