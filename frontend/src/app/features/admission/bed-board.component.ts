import { CommonModule } from '@angular/common';
import { ChangeDetectionStrategy, Component, computed, inject, OnInit, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import { AuthService } from '../../core/auth/auth.service';
import { AppointmentService, refusal } from '../appointments/appointment.service';
import { AdmissionRequest, BED_STATUS_TEXT, Bed, WARD_TYPES, Ward, WardType, wardTypeLabel } from './admission.models';
import { AdmissionService } from './admission.service';

/**
 * The bed board: every ward at this facility, each bed and who lies in it,
 * and the requests waiting for a bed, emergencies first. A nurse picks a
 * request and then a free bed to admit; a bed that is being cleaned or out
 * of service cannot be chosen. Hospital administrators set up wards and beds.
 */
@Component({
    changeDetection: ChangeDetectionStrategy.Eager,
    selector: 'selam-bed-board',
    imports: [CommonModule, FormsModule, RouterLink],
    template: `
    <div class="flex flex-col gap-5">
      <div class="flex flex-wrap items-center gap-3">
        <h1 class="font-display text-2xl font-bold mr-auto">Wards and beds</h1>
        <span class="text-sm text-slate">{{ freeBeds() }} free of {{ totalBeds() }} beds</span>
      </div>
      @if (error()) { <p role="alert" class="text-sm text-critical">{{ error() }}</p> }
      @if (notice()) { <p role="status" class="text-sm text-brand-deep font-semibold">{{ notice() }}</p> }

      <section class="bg-white border border-line rounded-card p-4 flex flex-col gap-3" aria-label="Waiting for a bed">
        <h2 class="text-sm font-bold">Waiting for a bed</h2>
        @if (requests().length === 0) { <p class="text-sm text-slate">Nobody is waiting for a bed.</p> }
        <ul class="flex flex-col gap-2">
          @for (r of requests(); track r.id) {
            <li class="flex flex-wrap items-center gap-3 text-sm border border-line rounded-field p-3"
                [class.border-brand]="chosen()?.id === r.id" [attr.aria-label]="name(r.patientId)">
              <span class="font-bold" [class.text-critical]="r.urgency === 'EMERGENCY'">{{ urgencyText[r.urgency] }}</span>
              <span class="font-semibold">{{ name(r.patientId) }}</span>
              <span class="text-slate">{{ wardLabel(r.wardType) }} · {{ r.reason }} · asked by {{ r.requestedByName }}, {{ r.requestedAt | date: 'd MMM, HH:mm' }}</span>
              @if (canAdmit()) {
                <button type="button" class="ml-auto min-h-[36px] px-3 rounded-field border border-brand text-brand-deep font-bold"
                        (click)="choose(r)">{{ chosen()?.id === r.id ? 'Choose a free bed below' : 'Find a bed' }}</button>
              }
            </li>
          }
        </ul>
        @if (chosen(); as c) {
          <div class="flex flex-wrap items-center gap-3 text-sm">
            <label for="admission-type" class="font-semibold">Admission type</label>
            <select id="admission-type" [(ngModel)]="admissionType" class="px-3 py-2 border border-line rounded-field">
              <option value="EMERGENCY">Emergency</option>
              <option value="ELECTIVE">Elective</option>
              <option value="TRANSFER_IN">Transfer in</option>
            </select>
            <button type="button" class="text-slate underline" (click)="chosen.set(null)">Stop choosing</button>
          </div>
        }
      </section>

      @if (wards().length === 0) { <p class="text-sm text-slate">No wards have been set up at this facility.</p> }
      @for (w of wards(); track w.id) {
        <section class="bg-white border border-line rounded-card p-4 flex flex-col gap-3" [attr.aria-label]="w.name">
          <div class="flex flex-wrap items-baseline gap-3">
            <h2 class="font-bold">{{ w.name }}</h2>
            <span class="text-sm text-slate">{{ wardLabel(w.wardType) }}{{ w.floor ? ', floor ' + w.floor : '' }} · {{ w.free }} free</span>
          </div>
          <ul class="grid grid-cols-[repeat(auto-fill,minmax(11rem,1fr))] gap-2">
            @for (b of w.beds; track b.id) {
              <li class="border rounded-field p-3 flex flex-col gap-1 text-sm"
                  [class.border-brand]="b.status === 'FREE'" [class.border-line]="b.status !== 'FREE'"
                  [attr.aria-label]="'Bed ' + b.label">
                <span class="font-bold">Bed {{ b.label }}{{ b.bay ? ' · ' + b.bay : '' }}</span>
                @if (b.occupant; as o) {
                  <a [routerLink]="['/admissions', o.admissionId]" class="font-semibold text-brand-deep underline">{{ name(o.patientId) }}</a>
                  <span class="text-slate">Since {{ o.admittedAt | date: 'd MMM' }} · {{ o.attendingDoctorName }}</span>
                  @if (o.status === 'DISCHARGE_PLANNED') { <span class="text-xs font-bold">Discharge planned</span> }
                } @else {
                  <span [class.text-slate]="b.status !== 'FREE'">{{ statusText[b.status] }}{{ b.statusNote ? ': ' + b.statusNote : '' }}</span>
                  @if (chosen() && b.status === 'FREE') {
                    <button type="button" (click)="admit(b)" [disabled]="busy()"
                            class="min-h-[36px] px-3 rounded-field bg-brand text-white font-bold disabled:opacity-50">Admit here</button>
                  }
                  @if (canManage() && !chosen()) {
                    <select [attr.aria-label]="'Status of bed ' + b.label" class="px-2 py-1 border border-line rounded-field"
                            [ngModel]="b.status" (ngModelChange)="pending[b.id] = $event">
                      <option value="FREE">Free</option>
                      <option value="CLEANING">Being cleaned</option>
                      <option value="ISOLATION">Kept for isolation</option>
                      <option value="OUT_OF_SERVICE">Out of service</option>
                    </select>
                    @if (pending[b.id] && pending[b.id] !== b.status) {
                      @if (pending[b.id] === 'ISOLATION' || pending[b.id] === 'OUT_OF_SERVICE') {
                        <input [attr.aria-label]="'Why, bed ' + b.label" [(ngModel)]="notes[b.id]" maxlength="300"
                               placeholder="Why" class="px-2 py-1 border border-line rounded-field" />
                      }
                      <button type="button" (click)="setStatus(b)" [disabled]="busy()"
                              class="min-h-[32px] px-2 rounded-field border border-brand text-brand-deep font-bold disabled:opacity-50">Save</button>
                    }
                  }
                }
              </li>
            }
          </ul>
          @if (canSetUp()) {
            <form class="flex flex-wrap items-end gap-2 text-sm" (ngSubmit)="addBed(w)">
              <label class="flex flex-col gap-1">Bed label
                <input [name]="'label-' + w.id" [(ngModel)]="bedLabels[w.id]" maxlength="20" class="px-2 py-1 border border-line rounded-field" />
              </label>
              <button type="submit" [disabled]="busy() || !(bedLabels[w.id] || '').trim()"
                      class="min-h-[36px] px-3 rounded-field border border-brand text-brand-deep font-bold disabled:opacity-50">Add bed</button>
            </form>
          }
        </section>
      }

      @if (canSetUp()) {
        <form class="bg-white border border-line rounded-card p-4 flex flex-wrap items-end gap-3 text-sm" (ngSubmit)="createWard()"
              aria-label="New ward">
          <label class="flex flex-col gap-1">Ward name
            <input name="wardName" [(ngModel)]="wardName" maxlength="120" class="px-3 py-2 border border-line rounded-field" />
          </label>
          <label class="flex flex-col gap-1">Kind
            <select name="wardType" [(ngModel)]="wardType" class="px-3 py-2 border border-line rounded-field">
              @for (t of wardTypes; track t.value) { <option [value]="t.value">{{ t.label }}</option> }
            </select>
          </label>
          <label class="flex flex-col gap-1">Floor
            <input name="floor" [(ngModel)]="floor" maxlength="20" class="px-3 py-2 border border-line rounded-field w-24" />
          </label>
          <button type="submit" [disabled]="busy() || wardName.trim().length < 2"
                  class="min-h-[40px] px-4 rounded-field bg-brand text-white font-bold disabled:opacity-50">Create ward</button>
        </form>
      }
    </div>
  `
})
export class BedBoardComponent implements OnInit {
  private readonly adt = inject(AdmissionService);
  private readonly patients = inject(AppointmentService);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);

  readonly wards = signal<Ward[]>([]);
  readonly requests = signal<AdmissionRequest[]>([]);
  readonly names = signal<Record<string, string>>({});
  readonly chosen = signal<AdmissionRequest | null>(null);
  readonly busy = signal(false);
  readonly error = signal<string | null>(null);
  readonly notice = signal<string | null>(null);
  readonly freeBeds = computed(() => this.wards().reduce((n, w) => n + w.free, 0));
  readonly totalBeds = computed(() => this.wards().reduce((n, w) => n + w.beds.length, 0));

  readonly statusText = BED_STATUS_TEXT;
  readonly wardTypes = WARD_TYPES;
  readonly urgencyText = { EMERGENCY: 'Emergency', URGENT: 'Urgent', ROUTINE: 'Routine' };
  readonly pending: Record<string, string> = {};
  readonly notes: Record<string, string> = {};
  readonly bedLabels: Record<string, string> = {};
  admissionType = 'EMERGENCY';
  wardName = '';
  wardType: WardType = 'MEDICAL';
  floor = '';

  ngOnInit(): void {
    this.load();
  }

  canAdmit(): boolean {
    return this.auth.hasPermission('admission.manage');
  }

  canManage(): boolean {
    return this.auth.hasPermission('admission.manage');
  }

  canSetUp(): boolean {
    return this.auth.hasPermission('ward.manage');
  }

  wardLabel(t: string): string {
    return wardTypeLabel(t);
  }

  name(patientId: string): string {
    return this.names()[patientId] ?? 'Patient';
  }

  load(): void {
    this.adt.board().subscribe({
      next: (wards) => {
        this.wards.set(wards);
        this.adt.requests().subscribe({
          next: (requests) => {
            this.requests.set(requests);
            const ids = [...requests.map((r) => r.patientId),
              ...wards.flatMap((w) => w.beds.map((b) => b.occupant?.patientId).filter((id): id is string => !!id))];
            this.patients.patients(ids).subscribe({
              next: (m) => this.names.set(Object.fromEntries([...m].map(([id, p]) => [id, p.restricted ? 'Restricted patient' : (p.fullName ?? 'Patient')]))),
              error: () => undefined
            });
          },
          error: (e) => this.error.set(refusal(e))
        });
      },
      error: (e) => this.error.set(refusal(e))
    });
  }

  choose(r: AdmissionRequest): void {
    this.chosen.set(this.chosen()?.id === r.id ? null : r);
    this.admissionType = r.urgency === 'EMERGENCY' ? 'EMERGENCY' : 'ELECTIVE';
  }

  admit(b: Bed): void {
    const r = this.chosen();
    if (!r) return;
    this.act(this.adt.admit(r.id, b.id, this.admissionType), (a) => {
      this.chosen.set(null);
      void this.router.navigateByUrl(`/admissions/${a.id}`);
    });
  }

  setStatus(b: Bed): void {
    const status = this.pending[b.id];
    this.act(this.adt.bedStatus(b.id, status, this.notes[b.id]), () => {
      delete this.pending[b.id];
      delete this.notes[b.id];
      this.notice.set(`Bed ${b.label} is now ${BED_STATUS_TEXT[status as Bed['status']].toLowerCase()}.`);
      this.load();
    });
  }

  createWard(): void {
    this.act(this.adt.createWard(this.wardName.trim(), this.wardType, this.floor.trim()), (w) => {
      this.notice.set(`${w.name} created. Add its beds.`);
      this.wardName = '';
      this.floor = '';
      this.load();
    });
  }

  addBed(w: Ward): void {
    this.act(this.adt.addBed(w.id, (this.bedLabels[w.id] ?? '').trim()), () => {
      this.bedLabels[w.id] = '';
      this.load();
    });
  }

  private act<T>(call: import('rxjs').Observable<T>, done: (v: T) => void): void {
    this.busy.set(true);
    this.error.set(null);
    this.notice.set(null);
    call.subscribe({
      next: (v) => {
        this.busy.set(false);
        done(v);
      },
      error: (e) => {
        this.busy.set(false);
        this.error.set(refusal(e));
        this.load();
      }
    });
  }
}
