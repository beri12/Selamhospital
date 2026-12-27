import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { ActivatedRoute, convertToParamMap, provideRouter } from '@angular/router';
import { AuthService } from '../../core/auth/auth.service';
import { apiInterceptor } from '../../core/http/api.interceptor';
import { WorkService } from '../../core/work/work.service';
import { reviewDue, reviewText } from './plan.models';
import { PlanComponent } from './plan.component';

const PLAN = {
  id: 'p1', patientId: 'x', problem: 'Hypertension', status: 'ACTIVE', leadId: 'u1', leadName: 'Dr One', reviewOn: '2027-01-04',
  startedByName: 'Dr One', startedAt: '2027-01-01T06:00:00Z', entries: [],
  goals: [{ id: 'g1', description: 'Below 140/90', status: 'OPEN' }],
  steps: [{ id: 's1', kind: 'MONITORING', description: 'Check pressure', byWhom: 'NURSE', status: 'ACTIVE' }]
};

function open(permissions: string[], userId = 'u1') {
  const refreshPlans = vi.fn();
  TestBed.configureTestingModule({
    imports: [PlanComponent],
    providers: [
      provideHttpClient(withInterceptors([apiInterceptor])), provideHttpClientTesting(), provideRouter([]),
      { provide: ActivatedRoute, useValue: { snapshot: { paramMap: convertToParamMap({ id: 'p1' }) } } },
      { provide: WorkService, useValue: { today: () => '2027-01-04', zone: signal('Africa/Addis_Ababa'), refreshPlans } },
      {
        provide: AuthService,
        useValue: { currentUser: signal({ userId }), facilityId: () => 'bole', isAuthenticated: () => true, hasPermission: (p: string) => permissions.includes(p) }
      }
    ]
  });
  const fixture = TestBed.createComponent(PlanComponent);
  fixture.detectChanges();
  const backend = TestBed.inject(HttpTestingController);
  backend.expectOne('/api/v1/treatment-plans/p1').flush({ success: true, data: PLAN });
  fixture.detectChanges();
  const el = fixture.nativeElement as HTMLElement;
  const buttons = () => Array.from(el.querySelectorAll('button')).map((b) => b.textContent!.trim());
  const press = (name: string) => {
    Array.from(el.querySelectorAll('button')).find((b) => b.textContent!.trim() === name)!.click();
    fixture.detectChanges();
  };
  return { fixture, backend, el, buttons, press, refreshPlans };
}

describe('Treatment plan', () => {
  it('knows when a review is due from local dates', () => {
    const p = { status: 'ACTIVE' as const, reviewOn: '2027-01-04' };
    expect(reviewDue(p, '2027-01-03')).toBe(false);
    expect(reviewDue(p, '2027-01-04')).toBe(true);
    expect(reviewDue({ ...p, status: 'COMPLETED' }, '2027-02-01')).toBe(false);
    expect(reviewText(p, '2027-01-04')).toBe('Review due today');
    expect(reviewText(p, '2027-01-05')).toBe('Review was due 4 Jan 2027');
  });

  it('lets a nurse report and finish steps, and nothing else', () => {
    const { buttons, press, backend } = open(['encounter.document'], 'n1');
    expect(buttons()).toEqual(['Add progress', 'Done']);
    press('Done');
    expect(backend.expectOne('/api/v1/treatment-plans/p1/steps/s1/settle').request.body).toEqual({ result: 'DONE', note: undefined });
  });

  it('offers closing to the lead only, and taking over to other doctors', () => {
    expect(open(['encounter.document', 'encounter.sign']).buttons()).toContain('Close the plan');
    TestBed.resetTestingModule();
    const other = open(['encounter.document', 'encounter.sign'], 'u2').buttons();
    expect(other).toContain('Take over');
    expect(other).not.toContain('Close the plan');
  });

  it('will not complete a plan with an open goal, and shows the plan again when someone settled it first', () => {
    const { el, press, backend, fixture, refreshPlans } = open(['encounter.document', 'encounter.sign']);
    press('Close the plan');
    expect(el.textContent).toContain('Say of each goal whether it was met first.');
    press('Met');
    backend.expectOne('/api/v1/treatment-plans/p1/goals/g1/settle').flush(
      { success: false, error: { code: 'ALREADY_SETTLED', message: 'This goal was already settled by Dr Two.' } }, { status: 409, statusText: 'Conflict' });
    backend.expectOne('/api/v1/treatment-plans/p1').flush({ success: true, data: { ...PLAN, goals: [{ ...PLAN.goals[0], status: 'MET' }] } });
    fixture.detectChanges();
    expect(el.querySelector('[role=alert]')!.textContent).toContain('already settled by Dr Two');
    expect(el.querySelector('[aria-label="Below 140/90"]')!.textContent).toContain('Met');
    expect(refreshPlans).not.toHaveBeenCalled();
  });
});
