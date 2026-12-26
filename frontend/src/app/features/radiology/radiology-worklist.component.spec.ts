import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { AuthService } from '../../core/auth/auth.service';
import { FacilityDirectory } from '../../core/organization/facility-directory.service';
import { RadiologyWorklistComponent } from './radiology-worklist.component';
import { Exam } from './radiology.models';

function exam(over: Partial<Exam> = {}): Exam {
  return {
    id: 'x1', clinicalOrderId: 'c1', encounterId: 'e1', patientId: 'p1', procedureCode: 'CT-HEAD', procedureName: 'CT head',
    modality: 'CT', contrastPolicy: 'NONE', priority: 'URGENT', status: 'REQUESTED', refusedReason: null,
    orderedAt: '2027-01-05T05:00:00Z', orderedByName: 'Dr Dawit', clinicalQuestion: 'Sudden headache; exclude bleed',
    accessionNumber: null, scheduledAt: null, room: null, scheduledByName: null, arrivedAt: null, arrivedByName: null,
    startedAt: null, startedByName: null, completedAt: null, completedByName: null, studyInstanceUid: null,
    seriesCount: null, imageCount: null, cancelledAt: null, cancelledReason: null, awaitingReview: false,
    reviewedByName: null, reviewedAt: null, pacsPatientId: null, stationAet: null, worklistStatus: null,
    worklistError: null, imageIssue: null, imagesCheckedAt: null, viewerUrl: null, pacsConnected: true,
    contrast: [], reports: [], ...over
  };
}

const PATIENT = { id: 'p1', restricted: false, fullName: 'Yonas Bekele', dateOfBirth: '1980-02-01', medicalRecordNumber: 'BOLE-000123' };

function setUp(permissions: string[]) {
  TestBed.configureTestingModule({
    imports: [RadiologyWorklistComponent],
    providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([]),
      { provide: AuthService, useValue: { facilityId: signal('f1'), hasPermission: (p: string) => permissions.includes(p) } },
      { provide: FacilityDirectory, useValue: { byId: signal(new Map([['f1', { id: 'f1', timeZone: 'Africa/Addis_Ababa' }]])) } }]
  });
  const fixture = TestBed.createComponent(RadiologyWorklistComponent);
  fixture.detectChanges();
  const backend = TestBed.inject(HttpTestingController);
  return { fixture, backend, el: fixture.nativeElement as HTMLElement, c: fixture.componentInstance };
}

/** Opens an exam as the worklist does, answering its requests. */
function openExam(t: ReturnType<typeof setUp>, e: Exam) {
  t.c.open(e.id);
  t.backend.expectOne(`/api/v1/radiology/exams/${e.id}`).flush({ success: true, data: e });
  t.backend.expectOne('/api/v1/patients/summaries').flush({ success: true, data: [PATIENT] });
  t.fixture.detectChanges();
}

const tabs = (el: HTMLElement) => Array.from(el.querySelectorAll('[role=tab]')).map((t) => t.textContent?.trim());
const button = (el: HTMLElement, text: string) =>
  Array.from(el.querySelectorAll('button')).find((b) => b.textContent?.trim() === text) as HTMLButtonElement | undefined;

describe('RadiologyWorklistComponent', () => {
  it('shows each person only the steps they may do', () => {
    const radiographer = setUp(['imaging.perform']);
    radiographer.backend.expectOne('/api/v1/radiology/worklist?stage=requested').flush({ success: true, data: [] });
    radiographer.fixture.detectChanges();
    expect(tabs(radiographer.el)).toEqual(['To book', 'Booked', 'Being scanned', 'Reported']);
    TestBed.resetTestingModule();

    const radiologist = setUp(['imaging.report']);
    radiologist.backend.expectOne('/api/v1/radiology/worklist?stage=to-report').flush({ success: true, data: [] });
    radiologist.fixture.detectChanges();
    expect(tabs(radiologist.el)).toEqual(['To report', 'Reported']);
    TestBed.resetTestingModule();

    // A radiologist who also performs scans sees every step, starting at the reports.
    const both = setUp(['imaging.perform', 'imaging.report']);
    both.backend.expectOne('/api/v1/radiology/worklist?stage=to-report').flush({ success: true, data: [] });
    both.fixture.detectChanges();
    expect(tabs(both.el)).toEqual(['To book', 'Booked', 'Being scanned', 'To report', 'Reported']);
  });

  it('books at the branch time and shows the clinical question', () => {
    const t = setUp(['imaging.perform']);
    t.backend.expectOne('/api/v1/radiology/worklist?stage=requested').flush({ success: true, data: [] });
    openExam(t, exam());
    expect(t.el.textContent).toContain('Sudden headache; exclude bleed');
    t.c.bookDate = '2027-01-05';
    t.c.bookTime = '09:10';
    t.c.room = ' CT room 1 ';
    t.c.book(t.c.selected()!);
    const req = t.backend.expectOne('/api/v1/radiology/exams/x1/schedule');
    expect(req.request.body).toEqual({ scheduledAt: '2027-01-05T06:10:00.000Z', room: 'CT room 1', stationAet: null });
    t.backend.verify();
  });

  it('marks arrival only once identity is checked, and offers to resend a failed worklist entry', () => {
    const t = setUp(['imaging.perform']);
    t.backend.expectOne('/api/v1/radiology/worklist?stage=requested').flush({ success: true, data: [] });
    openExam(t, exam({ status: 'SCHEDULED', accessionNumber: 'BOLE27000001', scheduledAt: '2027-01-05T06:10:00Z',
      room: 'CT room 1', worklistStatus: 'FAILED', worklistError: 'The PACS could not be reached.' }));
    expect(t.el.textContent).toContain('BOLE-000123');
    expect(t.el.textContent).toContain('The PACS could not be reached.');
    expect(button(t.el, 'Send to the worklist again')).toBeTruthy();
    expect(button(t.el, 'Mark as arrived')!.disabled).toBe(true);
    // The booking form starts from the booking, in branch time.
    expect(t.c.bookTime).toBe('09:10');
    t.c.identityChecked = true;
    t.fixture.detectChanges();
    expect(button(t.el, 'Mark as arrived')!.disabled).toBe(false);
  });

  it('signs only a saved draft, and only once images are attached', () => {
    const t = setUp(['imaging.report']);
    t.backend.expectOne('/api/v1/radiology/worklist?stage=to-report').flush({ success: true, data: [] });
    const draft = { id: 'r1', kind: 'REPORT' as const, findings: 'No bleed.', impression: 'Normal CT head.', status: 'DRAFT' as const,
      authorName: 'Dr Selam', updatedAt: '2027-01-05T07:00:00Z', signedAt: null, version: 3 };
    openExam(t, exam({ status: 'COMPLETED', reports: [draft] }));
    expect(t.c.impression).toBe('Normal CT head.');
    expect(t.el.textContent).toContain('A report is signed once the images are attached.');
    expect(button(t.el, 'Sign the report')!.disabled).toBe(true);
    TestBed.resetTestingModule();

    const u = setUp(['imaging.report']);
    u.backend.expectOne('/api/v1/radiology/worklist?stage=to-report').flush({ success: true, data: [] });
    openExam(u, exam({ status: 'COMPLETED', reports: [draft], studyInstanceUid: '1.2.3', seriesCount: 1, imageCount: 20,
      viewerUrl: 'http://localhost:8042/ohif/viewer?StudyInstanceUIDs=1.2.3' }));
    const viewer = Array.from(u.el.querySelectorAll('a')).find((a) => a.textContent?.includes('Open the images'))!;
    expect(viewer.getAttribute('href')).toBe('http://localhost:8042/ohif/viewer?StudyInstanceUIDs=1.2.3');
    expect(viewer.getAttribute('rel')).toContain('noopener');
    expect(button(u.el, 'Sign the report')!.disabled).toBe(false);
    u.c.impression = 'Normal CT head. No fracture.';
    u.fixture.detectChanges();
    expect(button(u.el, 'Sign the report')!.disabled).toBe(true);
    u.c.impression = 'Normal CT head.';
    u.c.sign(u.c.selected()!);
    expect(u.backend.expectOne('/api/v1/radiology/exams/x1/report/sign').request.body).toEqual({ version: 3 });
  });

  it('says so when no PACS is connected, without offering to look for images', () => {
    const t = setUp(['imaging.perform']);
    t.backend.expectOne('/api/v1/radiology/worklist?stage=requested').flush({ success: true, data: [] });
    openExam(t, exam({ status: 'IN_PROGRESS', pacsConnected: false }));
    expect(t.el.textContent).toContain('No PACS is connected');
    expect(button(t.el, 'Look for images')).toBeUndefined();
    expect(button(t.el, 'Scan completed')).toBeTruthy();
  });
});
