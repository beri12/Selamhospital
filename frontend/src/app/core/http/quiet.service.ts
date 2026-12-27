import { Injectable } from '@angular/core';
import { Observable, Subscription } from 'rxjs';

/**
 * Loads nobody asked for just now: the dashboard's panels and the notification
 * bell. A panel that fails says so itself; if each also raised the global
 * notice, one service being down would cover the screen in messages.
 */
@Injectable({ providedIn: 'root' })
export class QuietLoads {
  private depth = 0;

  /** True while a quiet request is being sent; read by the interceptor as the request passes. */
  get active(): boolean {
    return this.depth > 0;
  }

  run<T>(source: Observable<T>): Observable<T> {
    return new Observable<T>((subscriber) => {
      let inner: Subscription;
      this.depth++;
      try {
        inner = source.subscribe(subscriber);
      } finally {
        this.depth--;
      }
      return () => inner.unsubscribe();
    });
  }
}
