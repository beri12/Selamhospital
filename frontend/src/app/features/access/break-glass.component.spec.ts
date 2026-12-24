import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { AccessReviewsComponent } from './access-reviews.component';
import { BreakGlassComponent } from './break-glass.component';

const grant = {
  id: 'g1', patientId: 'p1', facilityId: 'f1', userId: 'u2', userName: 'Dr Hanna Girma',
  reason: 'Brought in unconscious, needs medication history', openedAt: '2027-01-04T05:10:00Z',
  expiresAt: '2027-01-04T06:10:00Z', reviewOutcome: null, reviewNote: null, reviewedByName: null, reviewedAt: null
};

describe('Break-glass', () => {
  let backend: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      imports: [BreakGlassComponent, AccessReviewsComponent],
      providers: [provideRouter([]), provideHttpClient(), provideHttpClientTesting()]
    });
    backend = TestBed.inject(HttpTestingController);
  });

  afterEach(() => backend.verify());

  it('needs a real reason, then opens the record and says it is recorded', () => {
    const fixture = TestBed.createComponent(BreakGlassComponent);
    fixture.componentInstance.patientId = 'p1';
    let opened = false;
    fixture.componentInstance.opened.subscribe(() => (opened = true));
    fixture.detectChanges();
    const el: HTMLElement = fixture.nativeElement;
    const button = el.querySelector('button') as HTMLButtonElement;
    expect(button.disabled).toBe(true);

    fixture.componentInstance.reason = 'too short';
    fixture.detectChanges();
    expect(button.disabled).toBe(true);
    fixture.componentInstance.reason = grant.reason;
    fixture.detectChanges();
    expect(button.disabled).toBe(false);
    button.click();
    const req = backend.expectOne('/api/v1/care-access/patients/p1/break-glass');
    expect(req.request.body).toEqual({ reason: grant.reason });
    req.flush({ success: true, data: grant });
    fixture.detectChanges();
    expect(opened).toBe(true);
    expect(el.textContent).toContain('Every view is recorded');
  });

  it('lets a reviewer mark an access not appropriate only with a note', () => {
    const fixture = TestBed.createComponent(AccessReviewsComponent);
    fixture.detectChanges();
    backend.expectOne((r) => r.url === '/api/v1/care-access/break-glass' && r.params.get('unreviewed') === 'true')
      .flush({ success: true, data: [grant] });
    backend.expectOne('/api/v1/patients/summaries')
      .flush({ success: true, data: [{ id: 'p1', restricted: false, fullName: 'Almaz Bekele' }] });
    fixture.detectChanges();
    const el: HTMLElement = fixture.nativeElement;
    expect(el.textContent).toContain("opened Almaz Bekele's record");
    const not = Array.from(el.querySelectorAll('button')).find((b) => b.textContent!.includes('Not appropriate'))!;
    expect(not.disabled).toBe(true);
    fixture.componentInstance.notes['g1'] = 'Not caring for this patient';
    fixture.detectChanges();
    not.click();
    const req = backend.expectOne('/api/v1/care-access/break-glass/g1/review');
    expect(req.request.body).toEqual({ outcome: 'INAPPROPRIATE', note: 'Not caring for this patient' });
    req.flush({ success: true, data: { ...grant, reviewOutcome: 'INAPPROPRIATE' } });
    backend.expectOne((r) => r.url === '/api/v1/care-access/break-glass').flush({ success: true, data: [] });
  });
});
