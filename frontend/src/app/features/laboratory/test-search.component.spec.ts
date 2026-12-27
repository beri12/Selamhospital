import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { AuthService } from '../../core/auth/auth.service';
import { turnaround } from './laboratory.models';
import { TestSearchComponent } from './test-search.component';

const HB = { id: 't1', code: 'HGB', name: 'Hemoglobin', description: null, department: 'Hematology', specimenType: 'Whole blood', container: 'EDTA tube',
  collectionInstructions: null, turnaroundMinutes: 60, matched: null, partOf: 'Complete blood count', favourite: false, orderedByYou: 0, measures: [] };

describe('TestSearchComponent', () => {
  const user = signal<{ userId: string } | null>({ userId: 'u1' });

  function setUp() {
    vi.useFakeTimers();
    TestBed.configureTestingModule({
      imports: [TestSearchComponent],
      providers: [provideHttpClient(), provideHttpClientTesting(), { provide: AuthService, useValue: { currentUser: user } }]
    });
    const fixture = TestBed.createComponent(TestSearchComponent);
    const backend = TestBed.inject(HttpTestingController);
    fixture.detectChanges();
    vi.advanceTimersByTime(0);
    backend.expectOne('/api/v1/lab/tests/search?q=').flush({ success: true, data: { tests: [], approximate: false, departments: ['Hematology'] } });
    fixture.detectChanges();
    return { fixture, backend, el: fixture.nativeElement as HTMLElement, c: fixture.componentInstance };
  }

  afterEach(() => vi.useRealTimers());

  it('asks once the typing pauses, and says when the names are only similar', () => {
    const { fixture, backend, el, c } = setUp();
    c.type('hemo');
    vi.advanceTimersByTime(100);
    c.type('hemoglobn');
    vi.advanceTimersByTime(250);
    backend.expectOne('/api/v1/lab/tests/search?q=hemoglobn').flush({ success: true, data: { tests: [HB], approximate: true, departments: [] } });
    fixture.detectChanges();
    expect(el.textContent).toContain('Nothing matches exactly');
    expect(el.textContent).toContain('Also measured in Complete blood count');
    backend.verify();
  });

  it('keeps a favourite, and offers the search again only to the same person', () => {
    const { fixture, backend, el, c } = setUp();
    c.type('hemoglobin');
    vi.advanceTimersByTime(250);
    backend.expectOne('/api/v1/lab/tests/search?q=hemoglobin').flush({ success: true, data: { tests: [HB], approximate: false, departments: [] } });
    fixture.detectChanges();
    el.querySelector<HTMLButtonElement>('[aria-label="Favourite Hemoglobin"]')!.click();
    const put = backend.expectOne('/api/v1/lab/tests/t1/favourite');
    expect(put.request.method).toBe('PUT');
    put.flush(null);
    fixture.detectChanges();
    expect(el.querySelector('[aria-label="Favourite Hemoglobin"]')!.getAttribute('aria-pressed')).toBe('true');
    expect(c.recent()).toEqual(['hemoglobin']);
    user.set({ userId: 'u2' });
    c.ngOnInit();
    expect(c.recent()).toEqual([]);
  });

  it('writes a turnaround the way people say it', () => {
    expect([30, 60, 90, 1440, 4320].map(turnaround)).toEqual(['30 min', '1 hour', '1.5 hours', '1 day', '3 days']);
  });
});
