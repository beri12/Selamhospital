import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { AuthService } from '../../core/auth/auth.service';
import { FacilityDirectory } from '../../core/organization/facility-directory.service';
import { CollectionComponent } from './collection.component';
import { WaitingSpecimen } from './laboratory.models';

const row = (id: string, patientId: string, over: Partial<WaitingSpecimen> = {}): WaitingSpecimen => ({
  id, patientId, testName: 'Blood count', specimenType: 'EDTA whole blood', container: 'EDTA tube, lavender top',
  collectionInstructions: null, priority: 'ROUTINE', orderedAt: '2027-01-04T06:00:00Z', orderingClinicianName: null,
  clinicalIndication: null, instructions: null, rejectionReason: null, rejectedAt: null, problem: null, ...over
});
const TUBE = { sampleId: 's1', orderId: 'o1', patientId: 'p1', testName: 'Blood count', specimenType: 'EDTA whole blood',
  barcode: 'BOLE27010400015', collectedAt: '2027-01-04T06:10:00Z', collectedByName: 'Tigist', labelsPrinted: 0 };

describe('CollectionComponent', () => {
  function setUp(waiting: WaitingSpecimen[], collected: unknown[] = []) {
    TestBed.configureTestingModule({
      imports: [CollectionComponent],
      providers: [provideHttpClient(), provideHttpClientTesting(),
        { provide: AuthService, useValue: { facilityId: signal('f1'), hasPermission: () => true, user: signal(null) } },
        { provide: FacilityDirectory, useValue: { byId: signal(new Map([['f1', { id: 'f1', timeZone: 'Africa/Addis_Ababa' }]])) } }]
    });
    const fixture = TestBed.createComponent(CollectionComponent);
    const backend = TestBed.inject(HttpTestingController);
    fixture.detectChanges();
    const list = () => backend.expectOne('/api/v1/lab/collection').flush({ success: true, data: { waiting, collected } });
    list();
    backend.expectOne('/api/v1/patients/summaries').flush({ success: true, data: [
      { id: 'p1', restricted: false, fullName: 'Yonas Bekele', dateOfBirth: '1980-02-01' },
      { id: 'p2', restricted: false, fullName: 'Hana Tesfaye' }] });
    fixture.detectChanges();
    return { fixture, backend, list, el: fixture.nativeElement as HTMLElement, c: fixture.componentInstance };
  }

  it('groups by patient, filters by specimen, and opens everything a patient needs', () => {
    const { c, el, fixture } = setUp([row('o1', 'p1', { priority: 'STAT' }), row('o2', 'p2', { specimenType: 'Urine' }),
      row('o3', 'p1', { specimenType: 'Serum', rejectionReason: 'Haemolysed', rejectedAt: '2027-01-04T06:00:00Z' })]);
    expect(c.rounds().map((r) => [r.patientId, r.rows.length])).toEqual([['p1', 2], ['p2', 1]]);
    c.specimen.set('Serum');
    expect(c.rounds().map((r) => r.patientId)).toEqual(['p1']);
    c.choose('p1');
    fixture.detectChanges();
    expect([...c.taking()]).toEqual(['o1', 'o3']);
    expect(el.textContent).toContain('EDTA tube, lavender top');
    expect(el.textContent).toContain('Haemolysed');
    // The nurse must hear the date of birth, not read it here.
    expect(el.textContent).not.toContain('1980');
  });

  it('needs the name and one more identifier, and forgets the answers with the patient', () => {
    const { c, backend, list, fixture, el } = setUp([row('o1', 'p1'), row('o2', 'p2')]);
    c.choose('p1');
    c.cardNumber = 'SLM-7K2Q-9MXD-4';
    expect(c.ready()).toBe(false);
    c.nameConfirmed = true;
    expect(c.ready()).toBe(true);
    c.confirmedBy = 'RELATIVE';
    expect(c.ready()).toBe(false);
    c.choose('p2');
    expect(c.ready()).toBe(false);
    expect([c.cardNumber, c.nameConfirmed, c.confirmedBy]).toEqual(['', false, 'PATIENT']);

    c.choose('p1');
    c.nameConfirmed = true;
    c.dateOfBirth = '1980-02-01';
    c.collect();
    const sent = backend.expectOne((r) => r.method === 'POST' && r.url === '/api/v1/lab/collection');
    expect(sent.request.body).toEqual({ patientId: 'p1', orderIds: ['o1'], identity: { nameConfirmed: true,
      confirmedBy: 'PATIENT', confirmedByName: null, cardNumber: null, dateOfBirth: '1980-02-01' } });
    sent.flush({ success: true, data: [TUBE] });
    list();
    fixture.detectChanges();
    expect(el.textContent).toContain('Stay with Yonas Bekele');
    expect(el.textContent).toContain('BOLE27010400015');
  });

  it('asks why before printing a label again', () => {
    const { c, el, fixture, backend } = setUp([], [{ ...TUBE, labelsPrinted: 1 }]);
    (el.querySelector('[aria-label="Print label BOLE27010400015 again"]') as HTMLButtonElement).click();
    fixture.detectChanges();
    expect((el.querySelector('form button[type=submit]:not([disabled])'))).toBeNull();
    c.print([{ ...TUBE, labelsPrinted: 1 }], ' Smudged ');
    expect(backend.expectOne('/api/v1/lab/labels').request.body).toEqual({ sampleIds: ['s1'], reason: 'Smudged' });
  });
});
