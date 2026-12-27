import { CommonModule } from '@angular/common';
import { ChangeDetectionStrategy, Component, computed, inject, OnInit, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { Observable, forkJoin, of } from 'rxjs';
import { AuthService } from '../../core/auth/auth.service';
import { Patient } from '../../shared/models/api.models';
import { PatientService } from '../reception/patient.service';
import {
  APPOINTMENT_TYPES, Appointment, AppointmentType, DayView, Doctor, PatientSummary, Slot, clockTime, words
} from './appointment.models';
import { AppointmentService, refusal } from './appointment.service';

/** Today's date where the workstation is; the service checks dates in the facility's own zone. */
function localToday(): string {
  const d = new Date();
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
}

/**
 * The day's appointments at this facility, and one doctor's slots for
 * booking. Every rule (slot in the schedule, not taken, not in the past,
 * patient not booked twice, check-in only on the day) is the appointment
 * service's; this screen shows its answer.
 */
@Component({
    changeDetection: ChangeDetectionStrategy.Eager,
    selector: 'selam-appointments',
    imports: [CommonModule, FormsModule, RouterLink],
    template: `
    <div class="flex flex-col gap-5 max-w-6xl">
      <div class="flex flex-wrap items-end gap-3">
        <h1 class="font-display text-2xl font-bold mr-auto">Appointments</h1>
        <label class="flex flex-col gap-1.5">
          <span class="text-xs font-semibold text-slate">Date</span>
          <input type="date" [ngModel]="date()" (ngModelChange)="setDate($event)" name="date"
                 class="min-h-[40px] px-3 border border-line rounded-field text-sm" />
        </label>
        @if (canBook) {
          <label class="flex flex-col gap-1.5">
            <span class="text-xs font-semibold text-slate">Doctor</span>
            <select [ngModel]="doctorId()" (ngModelChange)="setDoctor($event)" name="doctor"
                    class="min-h-[40px] px-2.5 border border-line rounded-field text-sm min-w-[200px]">
              <option [ngValue]="null">All doctors</option>
              @for (d of doctors(); track d.id) { <option [ngValue]="d.id">{{ d.fullName }}</option> }
            </select>
          </label>
        }
      </div>

      @if (error()) {
        <p role="alert" class="text-sm text-critical bg-danger-soft border border-danger/30 rounded-field px-3 py-2">{{ error() }}</p>
      }
      @if (notice()) {
        <p role="status" class="text-sm text-verified bg-success-soft border border-success/30 rounded-field px-3 py-2">{{ notice() }}</p>
      }

      @if (moving(); as m) {
        <p class="text-sm bg-brand-soft border border-line rounded-field px-3 py-2 flex items-center gap-3">
          Moving {{ nameOf(m.patientId) }}'s appointment: choose a free slot.
          <button type="button" (click)="moving.set(null)" class="ml-auto text-xs font-semibold underline">Stop moving</button>
        </p>
      }

      @if (canBook && !doctorId()) {
        <p class="text-sm text-slate">Choose a doctor to see free slots and book.</p>
      }

      @if (canBook && day(); as d) {
        <section class="bg-white border border-line rounded-card p-5 flex flex-col gap-3">
          <h2 class="text-base font-bold">{{ d.doctorName }} · slots</h2>
          @if (d.slots.length === 0) {
            <p class="text-sm text-slate">No clinic session on this day. Sessions are set under Clinic sessions.</p>
          } @else {
            <div class="flex flex-wrap gap-2">
              @for (s of d.slots; track s.start) {
                <button type="button" (click)="pick(s)" [disabled]="s.state !== 'FREE' || busy()"
                        [attr.aria-pressed]="chosen()?.start === s.start"
                        class="min-h-[38px] px-3 rounded-field border text-xs font-semibold tabular-nums disabled:cursor-not-allowed"
                        [class]="slotClass(s)">
                  {{ time(s.start) }}{{ s.state === 'BOOKED' ? ' · booked' : '' }}
                </button>
              }
            </div>
          }

          @if (chosen(); as s) {
            <form (ngSubmit)="book()" class="border-t border-line pt-4 flex flex-col gap-3">
              <h3 class="text-sm font-bold">Book {{ time(s.start) }}–{{ time(s.end) }}{{ s.room ? ', room ' + s.room : '' }}</h3>
              @if (patient(); as p) {
                <p class="text-sm flex items-center gap-3">
                  <span class="font-semibold">{{ p.fullName }}</span>
                  <span class="text-slate">{{ mrnOf(p) }}</span>
                  <button type="button" (click)="patient.set(null)" class="text-xs underline">Change</button>
                </p>
              } @else {
                <div class="flex flex-wrap items-end gap-3">
                  <label class="flex flex-col gap-1.5 flex-1 min-w-[240px]">
                    <span class="text-xs font-semibold text-slate">Patient: name, phone or MRN</span>
                    <input [(ngModel)]="term" name="term" class="min-h-[40px] px-3 border border-line rounded-field text-sm" />
                  </label>
                  <button type="button" (click)="search()" [disabled]="term.trim().length < 2"
                          class="min-h-[40px] px-4 rounded-control border border-line text-sm font-semibold disabled:opacity-60">Find</button>
                </div>
                @if (searched() && matches().length === 0) { <p class="text-sm text-slate">No registered patient matches.</p> }
                @for (p of matches(); track p.id) {
                  <button type="button" (click)="patient.set(p)"
                          class="text-left text-sm border border-line rounded-field px-3 py-2 hover:bg-brand-soft">
                    <span class="font-semibold">{{ p.fullName }}</span>
                    <span class="text-slate"> · {{ mrnOf(p) }}{{ p.ageYears != null ? ' · ' + p.ageYears + ' y' : '' }}</span>
                  </button>
                }
              }
              <div class="flex flex-wrap items-end gap-3">
                <label class="flex flex-col gap-1.5">
                  <span class="text-xs font-semibold text-slate">Type</span>
                  <select [(ngModel)]="type" name="type" class="min-h-[40px] px-2.5 border border-line rounded-field text-sm">
                    @for (t of types; track t) { <option [value]="t">{{ words(t) }}</option> }
                  </select>
                </label>
                <label class="flex flex-col gap-1.5 flex-1 min-w-[240px]">
                  <span class="text-xs font-semibold text-slate">Reason (optional, seen by clinic staff)</span>
                  <input [(ngModel)]="reason" name="reason" maxlength="500" class="min-h-[40px] px-3 border border-line rounded-field text-sm" />
                </label>
                <button type="submit" [disabled]="busy() || !patient()"
                        class="min-h-[40px] px-4 rounded-control bg-brand text-white text-sm font-bold disabled:opacity-60">Book</button>
                <button type="button" (click)="chosen.set(null)" class="min-h-[40px] px-3 text-sm text-slate">Cancel</button>
              </div>
            </form>
          }
        </section>
      }

      <section class="bg-white border border-line rounded-card overflow-x-auto">
        @if (appointments().length === 0) {
          <p class="text-sm text-slate p-6">{{ loading() ? 'Loading…' : 'No appointments on this day.' }}</p>
        } @else {
          <table class="w-full min-w-[860px] text-sm border-collapse">
            <thead>
              <tr class="text-left text-xs text-mute border-b border-line">
                <th class="py-2 px-3">Time</th><th class="py-2 px-3">Patient</th><th class="py-2 px-3">Doctor</th>
                <th class="py-2 px-3">Type</th><th class="py-2 px-3">Status</th><th class="py-2 px-3"></th>
              </tr>
            </thead>
            <tbody>
              @for (a of appointments(); track a.id) {
                <tr class="border-b border-line align-top">
                  <td class="py-2 px-3 tabular-nums">{{ time(a.start, a.timeZone) }}</td>
                  <td class="py-2 px-3">
                    @if (summary(a.patientId); as p) {
                      @if (p.restricted) { <span class="italic text-slate">Restricted record</span> }
                      @else {
                        <a [routerLink]="['/patients', a.patientId]" class="font-semibold text-brand-deep">{{ p.fullName }}</a>
                        <span class="block text-xs text-slate">{{ p.medicalRecordNumber }}</span>
                      }
                    } @else { <span class="text-mute">…</span> }
                  </td>
                  <td class="py-2 px-3">{{ a.doctorName }}<span class="block text-xs text-slate">{{ a.departmentName }}{{ a.room ? ' · ' + a.room : '' }}</span></td>
                  <td class="py-2 px-3">{{ words(a.type) }}</td>
                  <td class="py-2 px-3">
                    {{ words(a.status) }}{{ a.ticketNumber ? ' · ' + a.ticketNumber : '' }}
                    @if (a.cancelReason) { <span class="block text-xs text-slate">{{ a.cancelReason }}</span> }
                  </td>
                  <td class="py-2 px-3">
                    @if (a.status === 'BOOKED') {
                      <div class="flex flex-wrap gap-2 justify-end">
                        @if (canCheckIn) { <button type="button" (click)="checkIn(a)" [disabled]="busy()" class="min-h-[34px] px-3 rounded-field bg-brand text-white text-xs font-bold disabled:opacity-60">Check in</button> }
                        @if (canBook) {
                          <button type="button" (click)="startMove(a)" [disabled]="busy()" class="min-h-[34px] px-3 rounded-field border border-line text-xs font-semibold disabled:opacity-60">Move</button>
                          <button type="button" (click)="cancelling.set(a.id)" [disabled]="busy()" class="min-h-[34px] px-3 rounded-field border border-line text-xs font-semibold disabled:opacity-60">Cancel</button>
                        }
                        <button type="button" (click)="noShow(a)" [disabled]="busy()" class="min-h-[34px] px-3 rounded-field border border-line text-xs font-semibold text-slate disabled:opacity-60">Did not attend</button>
                      </div>
                      @if (cancelling() === a.id) {
                        <form (ngSubmit)="cancel(a)" class="flex gap-2 mt-2 justify-end">
                          <input [(ngModel)]="cancelReason" name="cancelReason" maxlength="500" placeholder="Reason for cancelling"
                                 aria-label="Reason for cancelling" class="min-h-[34px] px-2 border border-line rounded-field text-xs w-56" />
                          <button type="submit" [disabled]="busy() || !cancelReason.trim()" class="min-h-[34px] px-3 rounded-field bg-critical text-white text-xs font-bold disabled:opacity-60">Cancel appointment</button>
                        </form>
                      }
                    }
                  </td>
                </tr>
              }
            </tbody>
          </table>
        }
      </section>
    </div>
  `
})
export class AppointmentsComponent implements OnInit {
  private readonly api = inject(AppointmentService);
  private readonly patients = inject(PatientService);
  private readonly auth = inject(AuthService);
  private readonly route = inject(ActivatedRoute);

  readonly canBook = this.auth.hasPermission('appointment.manage');
  readonly canCheckIn = this.auth.hasPermission('queue.manage');
  readonly types = APPOINTMENT_TYPES;
  readonly words = words;

  readonly date = signal(localToday());
  readonly doctorId = signal<string | null>(null);
  readonly doctors = signal<Doctor[]>([]);
  readonly day = signal<DayView | null>(null);
  readonly appointments = signal<Appointment[]>([]);
  readonly names = signal<Map<string, PatientSummary>>(new Map());
  readonly chosen = signal<Slot | null>(null);
  readonly patient = signal<Patient | null>(null);
  readonly matches = signal<Patient[]>([]);
  readonly searched = signal(false);
  readonly moving = signal<Appointment | null>(null);
  readonly cancelling = signal<string | null>(null);
  readonly busy = signal(false);
  readonly loading = signal(false);
  readonly error = signal<string | null>(null);
  readonly notice = signal<string | null>(null);
  private readonly zone = computed(() => this.day()?.timeZone ?? this.appointments()[0]?.timeZone);

  term = '';
  type: AppointmentType = 'CONSULTATION';
  reason = '';
  cancelReason = '';

  ngOnInit(): void {
    if (this.canBook) {
      this.api.doctors().subscribe({ next: (d) => this.doctors.set(d), error: (e) => this.error.set(refusal(e)) });
    }
    const patientId = this.route.snapshot.queryParamMap.get('patientId');
    if (patientId && this.canBook) {
      this.patients.findById(patientId).subscribe({ next: (p) => this.patient.set(p), error: () => undefined });
    }
    this.load();
  }

  setDate(date: string): void {
    if (!date) return;
    this.date.set(date);
    this.chosen.set(null);
    this.load();
  }

  setDoctor(id: string | null): void {
    this.doctorId.set(id);
    this.chosen.set(null);
    this.load();
  }

  time(instant: string, zone?: string): string { return clockTime(instant, zone ?? this.zone()); }
  summary(id: string): PatientSummary | undefined { return this.names().get(id); }
  nameOf(id: string): string { return this.summary(id)?.fullName ?? 'the patient'; }
  mrnOf(p: Patient): string { return p.identifiers.find((i) => i.type === 'MRN')?.value ?? ''; }

  slotClass(s: Slot): string {
    if (this.chosen()?.start === s.start) return 'bg-brand text-white border-brand';
    if (s.state === 'FREE') return 'bg-white border-line hover:bg-brand-soft';
    return s.state === 'BOOKED' ? 'bg-canvas border-line text-slate' : 'bg-white border-line text-mute';
  }

  pick(s: Slot): void {
    const m = this.moving();
    if (m) {
      this.run(this.api.reschedule(m.id, s.start, this.doctorId() ?? undefined), 'Appointment moved.', () => this.moving.set(null));
      return;
    }
    this.chosen.set(s);
    this.notice.set(null);
  }

  search(): void {
    this.patients.search(this.term.trim(), 0, 8).subscribe({
      next: (page) => { this.matches.set(page.items); this.searched.set(true); },
      error: (e) => this.error.set(refusal(e))
    });
  }

  book(): void {
    const s = this.chosen();
    const p = this.patient();
    const doctor = this.doctorId();
    if (!s || !p || !doctor) return;
    this.run(this.api.book(p.id, doctor, s.start, this.type, this.reason.trim()), `Booked ${p.fullName} at ${this.time(s.start)}.`, () => {
      this.chosen.set(null);
      this.reason = '';
      this.matches.set([]);
      this.searched.set(false);
    });
  }

  startMove(a: Appointment): void {
    this.moving.set(a);
    this.chosen.set(null);
    if (this.doctorId() !== a.doctorId) this.setDoctor(a.doctorId);
  }

  cancel(a: Appointment): void {
    this.run(this.api.cancel(a.id, this.cancelReason.trim()), 'Appointment cancelled.', () => {
      this.cancelling.set(null);
      this.cancelReason = '';
    });
  }

  noShow(a: Appointment): void { this.run(this.api.noShow(a.id), 'Marked as did not attend.'); }

  checkIn(a: Appointment): void {
    this.run(this.api.checkIn(a.id), 'Checked in.', undefined, (done) => {
      if (done.ticketNumber) this.notice.set(`Checked in. Ticket ${done.ticketNumber}.`);
    });
  }

  private run(request: Observable<Appointment>, message: string, after?: () => void,
              withResult?: (a: Appointment) => void): void {
    this.busy.set(true);
    this.error.set(null);
    this.notice.set(null);
    request.subscribe({
      next: (result) => {
        this.busy.set(false);
        this.notice.set(message);
        withResult?.(result);
        after?.();
        this.load();
      },
      error: (e) => { this.busy.set(false); this.error.set(refusal(e)); this.load(); }
    });
  }

  private load(): void {
    const date = this.date();
    const doctor = this.doctorId();
    this.loading.set(true);
    forkJoin({
      list: this.api.appointments(date, doctor ?? undefined),
      day: doctor && this.canBook ? this.api.day(doctor, date) : of(null)
    }).subscribe({
      next: ({ list, day }) => {
        if (date !== this.date() || doctor !== this.doctorId()) return;
        this.loading.set(false);
        this.appointments.set(list);
        this.day.set(day);
        const missing = list.map((a) => a.patientId).filter((id) => !this.names().has(id));
        const m = this.moving();
        if (m && !this.names().has(m.patientId)) missing.push(m.patientId);
        if (missing.length > 0) {
          this.api.patients(missing).subscribe({
            next: (found) => this.names.update((n) => new Map([...n, ...found])),
            error: () => this.error.set('Patient names could not be loaded.')
          });
        }
      },
      error: (e) => { this.loading.set(false); this.error.set(refusal(e)); }
    });
  }
}
