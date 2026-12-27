import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { AuthService } from '../core/auth/auth.service';
import { WorkService } from '../core/work/work.service';
import { GlobalSearchComponent } from './global-search.component';

describe('GlobalSearchComponent', () => {
  it('opens the first result shown, even one that arrived after the typing', () => {
    const appointments = signal<unknown[]>([]);
    TestBed.configureTestingModule({
      imports: [GlobalSearchComponent],
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([]),
        { provide: AuthService, useValue: { hasPermission: (p: string) => p === 'patient.read', hasRole: () => false, currentUser: signal(null) } },
        { provide: WorkService, useValue: { zone: signal('Africa/Addis_Ababa'), appointments: { value: appointments }, labReview: { value: signal([]) },
          nameOf: () => 'Hana Girma', ownList: () => true, quietly: (x: unknown) => x } }]
    });
    const fixture = TestBed.createComponent(GlobalSearchComponent);
    const go = vi.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
    fixture.detectChanges();
    const c = fixture.componentInstance;
    c.type('hana');
    expect(c.current()).toBe(-1);
    appointments.set([{ id: 'a1', patientId: 'p1', start: '2027-01-04T06:00:00Z', status: 'BOOKED', doctorName: 'Dr Dawit', departmentName: 'General', ticketNumber: null }]);
    expect(c.current()).toBe(0);
    c.submit();
    expect(go).toHaveBeenCalledWith(['/patients/p1'], { queryParams: undefined });
  });
});
