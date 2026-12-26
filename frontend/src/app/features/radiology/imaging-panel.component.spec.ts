import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { AuthService } from '../../core/auth/auth.service';
import { ImagingPanelComponent } from './imaging-panel.component';
import { Exam } from './radiology.models';

function reported(over: Partial<Exam> = {}): Exam {
  return {
    id: 'x1', clinicalOrderId: 'c1', encounterId: 'e1', patientId: 'p1', procedureCode: 'CT-HEAD', procedureName: 'CT head',
    modality: 'CT', contrastPolicy: 'NONE', priority: 'ROUTINE', status: 'REPORTED', refusedReason: null,
    orderedAt: '2027-01-05T05:00:00Z', orderedByName: 'Dr Dawit', clinicalQuestion: 'Headache', accessionNumber: 'BOLE27000001',
    scheduledAt: null, room: null, scheduledByName: null, arrivedAt: null, arrivedByName: null, startedAt: null,
    startedByName: null, completedAt: null, completedByName: null, studyInstanceUid: '1.2.3', seriesCount: 1, imageCount: 20,
    cancelledAt: null, cancelledReason: null, awaitingReview: true, reviewedByName: null, reviewedAt: null,
    pacsPatientId: 'BOLE-000123', stationAet: null, worklistStatus: null, worklistError: null, imageIssue: null,
    imagesCheckedAt: null, viewerUrl: 'http://localhost:8042/ohif/viewer?StudyInstanceUIDs=1.2.3', pacsConnected: true,
    contrast: [],
    reports: [
      { id: 'r1', kind: 'REPORT', findings: 'No bleed.', impression: 'Normal CT head.', status: 'SIGNED', authorName: 'Dr Selam',
        updatedAt: '2027-01-05T07:00:00Z', signedAt: '2027-01-05T07:00:00Z', version: 2 },
      { id: 'r2', kind: 'ADDENDUM', findings: null, impression: 'Small old infarct, left occipital.', status: 'SIGNED',
        authorName: 'Dr Selam', updatedAt: '2027-01-05T08:00:00Z', signedAt: '2027-01-05T08:00:00Z', version: 0 }
    ],
    ...over
  };
}

const PROCEDURE = { id: 'p-ct', code: 'CT-HEAD', name: 'CT head', modality: 'CT', bodyPart: 'Head', contrast: 'NONE',
  durationMinutes: 15, preparation: 'Remove metal from the head and neck.', active: true, version: 0, updatedAt: '' };

function setUp(permissions: string[]) {
  TestBed.configureTestingModule({
    imports: [ImagingPanelComponent],
    providers: [provideHttpClient(), provideHttpClientTesting(),
      { provide: AuthService, useValue: { facilityId: signal('f1'), hasPermission: (p: string) => permissions.includes(p) } }]
  });
  const fixture = TestBed.createComponent(ImagingPanelComponent);
  fixture.componentRef.setInput('encounterId', 'e1');
  fixture.componentRef.setInput('open', true);
  fixture.detectChanges();
  return { fixture, backend: TestBed.inject(HttpTestingController), el: fixture.nativeElement as HTMLElement, c: fixture.componentInstance };
}

describe('ImagingPanelComponent', () => {
  it('shows the signed report and its addendum, and asks the doctor to confirm reading it', () => {
    const { fixture, backend, el } = setUp(['order.place']);
    backend.expectOne('/api/v1/radiology/procedures?activeOnly=true').flush({ success: true, data: [PROCEDURE] });
    backend.expectOne('/api/v1/radiology/exams?encounterId=e1').flush({ success: true, data: [reported()] });
    backend.expectOne('/api/v1/encounters/e1/orders').flush({ success: true, data: [] });
    fixture.detectChanges();
    expect(el.textContent).toContain('Normal CT head.');
    expect(el.textContent).toContain('Small old infarct, left occipital.');
    const read = Array.from(el.querySelectorAll('button')).find((b) => b.textContent?.includes('I have read this report'))!;
    read.click();
    backend.expectOne('/api/v1/radiology/exams/x1/review').flush({ success: true, data: reported({ awaitingReview: false, reviewedByName: 'Dr Dawit' }) });
    fixture.detectChanges();
    expect(el.textContent).toContain('Read by Dr Dawit');
    backend.verify();
  });

  it('orders an examination with its clinical question', () => {
    const { fixture, backend, el, c } = setUp(['order.place']);
    backend.expectOne('/api/v1/radiology/procedures?activeOnly=true').flush({ success: true, data: [PROCEDURE] });
    backend.expectOne('/api/v1/radiology/exams?encounterId=e1').flush({ success: true, data: [] });
    backend.expectOne('/api/v1/encounters/e1/orders').flush({ success: true, data: [] });
    fixture.detectChanges();
    c.procedureId = 'p-ct';
    fixture.detectChanges();
    expect(el.textContent).toContain('Remove metal from the head and neck.');
    const submit = Array.from(el.querySelectorAll('button')).find((b) => b.textContent?.includes('Order examination'))!;
    expect(submit.disabled).toBe(true);
    c.question = ' Head injury, on warfarin ';
    c.priority = 'URGENT';
    c.place();
    const req = backend.expectOne('/api/v1/encounters/e1/orders');
    expect(req.request.body).toEqual({ orderType: 'IMAGING', itemCode: 'CT-HEAD', itemName: 'CT head', priority: 'URGENT',
      instructions: 'Head injury, on warfarin' });
  });
});
