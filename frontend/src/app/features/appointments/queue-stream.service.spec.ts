import type { MockInstance } from 'vitest';
import { TestBed } from '@angular/core/testing';
import { of } from 'rxjs';
import { AuthService } from '../../core/auth/auth.service';
import { QueueStreamService } from './queue-stream.service';

function streamOf(...chunks: string[]): Response {
  const encoder = new TextEncoder();
  const body = new ReadableStream<Uint8Array>({
    start(controller) {
      chunks.forEach((c) => controller.enqueue(encoder.encode(c)));
      // Left open, as the service leaves it, until the subscriber goes.
    }
  });
  return new Response(body, { status: 200, headers: { 'Content-Type': 'text/event-stream' } });
}

describe('QueueStreamService', () => {
  let token = 'a1';
  const auth = { get token() { return token; }, refresh: vi.fn() };
  let fetchSpy: MockInstance<typeof fetch>;

  beforeEach(() => {
    token = 'a1';
    auth.refresh.mockClear();
    auth.refresh.mockImplementation(() => { token = 'a2'; return of('a2'); });
    TestBed.configureTestingModule({ providers: [{ provide: AuthService, useValue: auth }] });
    fetchSpy = vi.spyOn(window, 'fetch');
  });

  it('sends the bearer token and reports ready and changes, ignoring keep-alives', async () => {
    fetchSpy.mockResolvedValue(streamOf('event:ready\ndata:{}\n\n', ':keep-alive\n\n',
      'event:queue\ndata:{"departmentId":"d1"}\n', '\n'));
    const seen: string[] = [];
    const sub = TestBed.inject(QueueStreamService).watch('d1').subscribe((v) => seen.push(v));
    await new Promise((r) => setTimeout(r, 30));
    sub.unsubscribe();

    expect(seen).toEqual(['ready', 'changed']);
    const [url, init] = fetchSpy.mock.lastCall! as [string, RequestInit];
    expect(url).toBe('/api/v1/clinics/d1/queue/stream');
    expect((init.headers as Record<string, string>)['Authorization']).toBe('Bearer a1');
  });

  it('renews the token once on a 401 and reconnects with the new one', async () => {
    fetchSpy.mockResolvedValueOnce(new Response(null, { status: 401 }))
      .mockResolvedValueOnce(streamOf('event: ready\r\ndata: {}\r\n\r\n'));
    const seen: string[] = [];
    const sub = TestBed.inject(QueueStreamService).watch('d1').subscribe((v) => seen.push(v));
    await new Promise((r) => setTimeout(r, 30));
    sub.unsubscribe();

    expect(auth.refresh).toHaveBeenCalledTimes(1);
    const second = fetchSpy.mock.calls[1][1] as RequestInit;
    expect((second.headers as Record<string, string>)['Authorization']).toBe('Bearer a2');
    expect(seen).toEqual(['ready']);
  });

  it('reports the stream down when it cannot connect', async () => {
    fetchSpy.mockResolvedValue(new Response(null, { status: 503 }));
    const seen: string[] = [];
    const sub = TestBed.inject(QueueStreamService).watch('d1').subscribe((v) => seen.push(v));
    await new Promise((r) => setTimeout(r, 30));
    sub.unsubscribe();
    expect(seen).toEqual(['down']);
  });
});
