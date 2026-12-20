import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { ActivatedRoute, Router, convertToParamMap, provideRouter } from '@angular/router';
import { AuthService } from '../../core/auth/auth.service';
import { AdmissionComponent } from './admission.component';
import { AdmissionRequestComponent } from './admission-request.component';
import { BedBoardComponent } from './bed-board.component';

const ward = {
  id: 'w1', name: 'Medical ward A', wardType: 'MEDICAL', floor: '2', active: true, free: 1,
  beds: [
    { id: 'b1', label: 'A1', status: 'FREE', occupant: null },
    { id: 'b2', label: 'A2', status: 'OCCUPIED',
      occupant: { admissionId: 'a9', patientId: 'p9', admittedAt: '2027-01-03T08:00:00Z', attendingDoctorName: 'Dr Abebe', status: 'ADMITTED' } },
    { id: 'b3', label: 'A3', status: 'CLEANING', occupant: null }
  ]
};
const request = {
  id: 'r1', patientId: 'p1', wardType: 'MEDICAL', urgency: 'EMERGENCY', reason: 'Pneumonia, IV antibiotics',
  status: 'WAITING', requestedByName: 'Dr Abebe', requestedAt: '2027-01-04T05:00:00Z'
};
const admission = {
  id: 'a1', patientId: 'p1', requestId: 'r1', status: 'ADMITTED', admissionType: 'EMERGENCY',
  admittedAt: '2027-01-04T05:10:00Z', admittedByName: 'Hanna Girma', attendingDoctorName: 'Dr Abebe',
  reason: 'Pneumonia, IV antibiotics',
  current: { wardId: 'w1', wardName: 'Medical ward A', bedId: 'b1', bedLabel: 'A1', from: '2027-01-04T05:10:00Z', to: null },
  stays: [{ wardId: 'w1', wardName: 'Medical ward A', bedId: 'b1', bedLabel: 'A1', from: '2027-01-04T05:10:00Z', to: null }],
  transfers: []
};

function setUp(permissions: string[], routeId?: string) {
  TestBed.configureTestingModule({
    imports: [BedBoardComponent, AdmissionComponent, AdmissionRequestComponent],
    providers: [
      provideRouter([]), provideHttpClient(), provideHttpClientTesting(),
      { provide: AuthService, useValue: { hasPermission: (p: string) => permissions.includes(p) } },
      ...(routeId ? [{ provide: ActivatedRoute, useValue: { snapshot: { paramMap: convertToParamMap({ id: routeId }) } } }] : [])
    ]
  });
  return TestBed.inject(HttpTestingController);
}

function names(backend: HttpTestingController, ...ids: string[]) {
  backend.expectOne('/api/v1/patients/summaries')
    .flush({ success: true, data: ids.map((id) => ({ id, restricted: false, fullName: id === 'p1' ? 'Almaz Bekele' : 'Kebede Ali' })) });
}

describe('Bed board', () => {
  it('admits a waiting patient only to a free bed, then opens the stay', () => {
    const backend = setUp(['admission.manage']);
    const router = TestBed.inject(Router);
    const navigate = spyOn(router, 'navigateByUrl').and.resolveTo(true);
    const fixture = TestBed.createComponent(BedBoardComponent);
    fixture.detectChanges();
    backend.expectOne('/api/v1/wards').flush({ success: true, data: [ward] });
    backend.expectOne('/api/v1/admissions/requests').flush({ success: true, data: [request] });
    names(backend, 'p1', 'p9');
    fixture.detectChanges();
    const el: HTMLElement = fixture.nativeElement;
    expect(el.textContent).toContain('Almaz Bekele');
    expect(el.textContent).toContain('Being cleaned');
    expect(el.textContent).toContain('1 free of 3 beds');

    (el.querySelector('[aria-label="Almaz Bekele"] button') as HTMLButtonElement).click();
    fixture.detectChanges();
    const admitButtons = Array.from(el.querySelectorAll('button')).filter((b) => b.textContent?.includes('Admit here'));
    expect(admitButtons.length).withContext('only the free bed').toBe(1);
    expect(el.querySelector('[aria-label="Bed A1"]')?.textContent).toContain('Admit here');
    admitButtons[0].click();
    const req = backend.expectOne('/api/v1/admissions');
    expect(req.request.body).toEqual({ requestId: 'r1', bedId: 'b1', admissionType: 'EMERGENCY' });
    req.flush({ success: true, data: admission });
    expect(navigate).toHaveBeenCalledWith('/admissions/a1');
    backend.verify();
  });

  it('shows the service refusal when the bed was just taken', () => {
    const backend = setUp(['admission.manage']);
    const fixture = TestBed.createComponent(BedBoardComponent);
    fixture.detectChanges();
    backend.expectOne('/api/v1/wards').flush({ success: true, data: [ward] });
    backend.expectOne('/api/v1/admissions/requests').flush({ success: true, data: [request] });
    names(backend, 'p1', 'p9');
    fixture.componentInstance.choose(request as never);
    fixture.componentInstance.admit(ward.beds[0] as never);
    backend.expectOne('/api/v1/admissions').flush(
      { success: false, error: { code: 'BED_NOT_FREE', message: 'That bed was just taken.' } }, { status: 409, statusText: 'Conflict' });
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('[role=alert]').textContent).toContain('That bed was just taken.');
    backend.expectOne('/api/v1/wards').flush({ success: true, data: [ward] });
    backend.expectOne('/api/v1/admissions/requests').flush({ success: true, data: [] });
    names(backend, 'p9');
    backend.verify();
  });

  it('offers no admitting or ward set-up to a doctor', () => {
    const backend = setUp(['admission.request']);
    const fixture = TestBed.createComponent(BedBoardComponent);
    fixture.detectChanges();
    backend.expectOne('/api/v1/wards').flush({ success: true, data: [ward] });
    backend.expectOne('/api/v1/admissions/requests').flush({ success: true, data: [request] });
    names(backend, 'p1', 'p9');
    fixture.detectChanges();
    const el: HTMLElement = fixture.nativeElement;
    expect(el.textContent).not.toContain('Find a bed');
    expect(el.textContent).not.toContain('Create ward');
    expect(el.querySelector('select')).toBeNull();
    backend.verify();
  });
});

describe('Admission', () => {
  it('discharges only after the summary is signed and the bill cleared', () => {
    const backend = setUp(['admission.manage'], 'a1');
    const fixture = TestBed.createComponent(AdmissionComponent);
    fixture.detectChanges();
    backend.expectOne('/api/v1/admissions/a1').flush({ success: true, data: admission });
    names(backend, 'p1');
    backend.expectOne('/api/v1/wards').flush({ success: true, data: [ward] });
    fixture.detectChanges();
    const el: HTMLElement = fixture.nativeElement;
    const discharge = Array.from(el.querySelectorAll('button')).find((b) => b.textContent?.includes('Discharge')) as HTMLButtonElement;
    expect(discharge.disabled).toBeTrue();
    expect(el.textContent).toContain("Waiting for the doctor's signed summary.");
    expect(el.textContent).toContain('Waiting for billing to clear the bill.');

    fixture.componentInstance.a.set({ ...admission, status: 'DISCHARGE_PLANNED', summarySignedAt: '2027-01-06T09:00:00Z',
      dischargeSummary: 'Improved on IV ceftriaxone.', summarySignedByName: 'Dr Abebe', clearedAt: '2027-01-06T10:00:00Z',
      clearanceBasis: 'PAID', clearanceReference: 'BOLE-INV-1', clearedByName: 'Tigist Alemu' } as never);
    fixture.detectChanges();
    expect(discharge.disabled).toBeFalse();
    discharge.click();
    const req = backend.expectOne('/api/v1/admissions/a1/discharge');
    expect(req.request.body).toEqual({ destination: 'HOME' });
    req.flush({ success: true, data: { ...admission, status: 'DISCHARGED', current: null, dischargedAt: '2027-01-06T11:00:00Z',
      dischargedByName: 'Hanna Girma', destination: 'HOME' } });
    fixture.detectChanges();
    expect(el.textContent).toContain('Home, discharged by Hanna Girma');
    backend.verify();
  });

  it('lets a cashier record payment but not a deferral', () => {
    const backend = setUp(['billing.collect'], 'a1');
    const fixture = TestBed.createComponent(AdmissionComponent);
    fixture.detectChanges();
    backend.expectOne('/api/v1/admissions/a1').flush({ success: true, data: admission });
    names(backend, 'p1');
    fixture.detectChanges();
    const el: HTMLElement = fixture.nativeElement;
    const options = Array.from(el.querySelectorAll('select[name=basis] option')).map((o) => o.textContent?.trim());
    expect(options).toEqual(['Paid in full']);
    expect(el.textContent).not.toContain('Move to another bed');
    expect(el.textContent).not.toContain('Sign summary');
    backend.verify();
  });
});

describe('Admission request in a consultation', () => {
  it('asks for admission with a reason and says the ward will choose the bed', () => {
    const backend = setUp(['admission.request']);
    const fixture = TestBed.createComponent(AdmissionRequestComponent);
    fixture.componentInstance.patientId = 'p1';
    fixture.componentInstance.encounterId = 'e1';
    fixture.componentInstance.open = true;
    fixture.componentInstance.ngOnChanges();
    backend.expectOne((r) => r.url === '/api/v1/admissions' && r.params.get('patientId') === 'p1')
      .flush({ success: true, data: [] });
    fixture.detectChanges();
    fixture.componentInstance.reason = 'Pneumonia, IV antibiotics';
    fixture.componentInstance.ask();
    const req = backend.expectOne('/api/v1/admissions/requests');
    expect(req.request.body).toEqual({ patientId: 'p1', encounterId: 'e1', wardType: 'MEDICAL', urgency: 'URGENT',
      reason: 'Pneumonia, IV antibiotics' });
    req.flush({ success: true, data: { ...request, urgency: 'URGENT' } });
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('The ward will choose the bed');
    backend.verify();
  });
});
