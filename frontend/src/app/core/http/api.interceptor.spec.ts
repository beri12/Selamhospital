import { HttpClient, HttpContext, provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { NotificationService } from '../../shared/components/notification.service';
import { SyncQueueService } from '../sync-queue.service';
import { LIVE_ONLY, SHOWS_OWN_ERRORS, apiInterceptor } from './api.interceptor';

describe('apiInterceptor offline path', () => {
  let http: HttpClient;
  let backend: HttpTestingController;
  const queue = { enqueue: jasmine.createSpy('enqueue') };
  const notifications = jasmine.createSpyObj('NotificationService', ['info', 'error', 'warn', 'success']);

  beforeEach(() => {
    queue.enqueue.calls.reset();
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(withInterceptors([apiInterceptor])),
        provideHttpClientTesting(),
        { provide: SyncQueueService, useValue: queue },
        { provide: NotificationService, useValue: notifications }
      ]
    });
    http = TestBed.inject(HttpClient);
    backend = TestBed.inject(HttpTestingController);
  });

  afterEach(() => backend.verify());

  it('queues an ordinary write when the link is down', () => {
    http.post('/api/v1/patients', {}).subscribe({ error: () => undefined });
    backend.expectOne('/api/v1/patients').error(new ProgressEvent('error'), { status: 0 });
    expect(queue.enqueue).toHaveBeenCalledTimes(1);
  });

  it('does not queue a live-only write, such as calling the next patient', () => {
    const context = new HttpContext().set(SHOWS_OWN_ERRORS, true).set(LIVE_ONLY, true);
    let failed = false;
    http.post('/api/v1/clinics/d1/queue/call-next', {}, { context }).subscribe({ error: () => (failed = true) });
    backend.expectOne('/api/v1/clinics/d1/queue/call-next').error(new ProgressEvent('error'), { status: 0 });
    expect(queue.enqueue).not.toHaveBeenCalled();
    expect(failed).toBeTrue();
    expect(notifications.error).toHaveBeenCalled();
  });
});
