import { CommonModule } from '@angular/common';
import { ChangeDetectionStrategy, Component, inject, OnInit, signal } from '@angular/core';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { Clinic, CreateSchedule, Doctor, Schedule, WEEKDAYS, Weekday, words } from './appointment.models';
import { AppointmentService, refusal } from './appointment.service';

/**
 * Weekly clinic sessions: which doctor sees patients in which clinic, on which
 * day, from when to when, in slots of how long. Times are the facility's local
 * time. The appointment service refuses clashes, unknown doctors and inactive
 * clinics, and will not end a session that still has bookings after its last day.
 */
@Component({
    changeDetection: ChangeDetectionStrategy.Eager,
    selector: 'selam-schedules',
    imports: [CommonModule, ReactiveFormsModule],
    template: `
    <div class="flex flex-col gap-5 max-w-6xl">
      <h1 class="font-display text-2xl font-bold">Clinic sessions</h1>

      @if (error()) {
        <p role="alert" class="text-sm text-critical bg-danger-soft border border-danger/30 rounded-field px-3 py-2">{{ error() }}</p>
      }

      <section class="bg-white border border-line rounded-card overflow-x-auto">
        @if (schedules().length === 0) {
          <p class="text-sm text-slate p-6">No sessions are set at this facility yet.</p>
        } @else {
          <table class="w-full min-w-[820px] text-sm border-collapse">
            <thead>
              <tr class="text-left text-xs text-mute border-b border-line">
                <th class="py-2 px-3">Doctor</th><th class="py-2 px-3">Clinic</th><th class="py-2 px-3">Day</th>
                <th class="py-2 px-3">Hours</th><th class="py-2 px-3">Slot</th><th class="py-2 px-3">Room</th>
                <th class="py-2 px-3">Runs</th><th class="py-2 px-3"></th>
              </tr>
            </thead>
            <tbody>
              @for (s of schedules(); track s.id) {
                <tr class="border-b border-line">
                  <td class="py-2 px-3 font-semibold">{{ s.doctorName }}</td>
                  <td class="py-2 px-3">{{ s.departmentName }}</td>
                  <td class="py-2 px-3">{{ words(s.day) }}</td>
                  <td class="py-2 px-3 tabular-nums">{{ s.startTime.slice(0, 5) }}–{{ s.endTime.slice(0, 5) }}</td>
                  <td class="py-2 px-3">{{ s.slotMinutes }} min</td>
                  <td class="py-2 px-3">{{ s.room }}</td>
                  <td class="py-2 px-3 tabular-nums">{{ s.validFrom }}{{ s.validTo ? ' to ' + s.validTo : ' onwards' }}</td>
                  <td class="py-2 px-3">
                    @if (ending() === s.id) {
                      <form (ngSubmit)="end(s)" class="flex gap-2 justify-end items-center">
                        <label class="text-xs text-slate">Last day
                          <input type="date" #last class="ml-1 min-h-[34px] px-2 border border-line rounded-field text-xs"
                                 (change)="lastDay = last.value" />
                        </label>
                        <button type="submit" [disabled]="busy() || !lastDay"
                                class="min-h-[34px] px-3 rounded-field bg-brand text-white text-xs font-bold disabled:opacity-60">End</button>
                      </form>
                    } @else if (!s.validTo) {
                      <button type="button" (click)="ending.set(s.id); lastDay = ''"
                              class="min-h-[34px] px-3 rounded-field border border-line text-xs font-semibold">End session</button>
                    }
                  </td>
                </tr>
              }
            </tbody>
          </table>
        }
      </section>

      <section class="bg-white border border-line rounded-card p-5 flex flex-col gap-4">
        <h2 class="text-base font-bold">Add a session</h2>
        @if (doctors().length === 0 || clinics().length === 0) {
          <p class="text-sm text-slate">
            A session needs an active doctor assigned to this facility and an active clinical department.
          </p>
        }
        <form [formGroup]="form" (ngSubmit)="create()" class="grid grid-cols-1 md:grid-cols-4 gap-3 items-end">
          <label class="flex flex-col gap-1.5">
            <span class="text-xs font-semibold text-slate">Doctor</span>
            <select formControlName="doctorId" class="min-h-[40px] px-2.5 border border-line rounded-field text-sm">
              @for (d of doctors(); track d.id) { <option [value]="d.id">{{ d.fullName }}</option> }
            </select>
          </label>
          <label class="flex flex-col gap-1.5">
            <span class="text-xs font-semibold text-slate">Clinic</span>
            <select formControlName="departmentId" class="min-h-[40px] px-2.5 border border-line rounded-field text-sm">
              @for (c of clinics(); track c.id) { <option [value]="c.id">{{ c.name }}</option> }
            </select>
          </label>
          <label class="flex flex-col gap-1.5">
            <span class="text-xs font-semibold text-slate">Day</span>
            <select formControlName="day" class="min-h-[40px] px-2.5 border border-line rounded-field text-sm">
              @for (d of weekdays; track d) { <option [value]="d">{{ words(d) }}</option> }
            </select>
          </label>
          <label class="flex flex-col gap-1.5">
            <span class="text-xs font-semibold text-slate">Room</span>
            <input formControlName="room" maxlength="60" class="min-h-[40px] px-3 border border-line rounded-field text-sm" />
          </label>
          <label class="flex flex-col gap-1.5">
            <span class="text-xs font-semibold text-slate">Starts</span>
            <input type="time" formControlName="startTime" class="min-h-[40px] px-3 border border-line rounded-field text-sm" />
          </label>
          <label class="flex flex-col gap-1.5">
            <span class="text-xs font-semibold text-slate">Ends</span>
            <input type="time" formControlName="endTime" class="min-h-[40px] px-3 border border-line rounded-field text-sm" />
          </label>
          <label class="flex flex-col gap-1.5">
            <span class="text-xs font-semibold text-slate">Slot length (minutes)</span>
            <input type="number" min="5" max="240" formControlName="slotMinutes" class="min-h-[40px] px-3 border border-line rounded-field text-sm" />
          </label>
          <span></span>
          <label class="flex flex-col gap-1.5">
            <span class="text-xs font-semibold text-slate">First day</span>
            <input type="date" formControlName="validFrom" class="min-h-[40px] px-3 border border-line rounded-field text-sm" />
          </label>
          <label class="flex flex-col gap-1.5">
            <span class="text-xs font-semibold text-slate">Last day (optional)</span>
            <input type="date" formControlName="validTo" class="min-h-[40px] px-3 border border-line rounded-field text-sm" />
          </label>
          <div class="md:col-span-2 flex justify-end">
            <button type="submit" [disabled]="busy() || form.invalid"
                    class="min-h-[40px] px-4 rounded-control bg-brand text-white text-sm font-bold disabled:opacity-60">Add session</button>
          </div>
        </form>
      </section>
    </div>
  `
})
export class SchedulesComponent implements OnInit {
  private readonly api = inject(AppointmentService);
  private readonly fb = inject(FormBuilder);

  readonly weekdays = WEEKDAYS;
  readonly words = words;
  readonly schedules = signal<Schedule[]>([]);
  readonly doctors = signal<Doctor[]>([]);
  readonly clinics = signal<Clinic[]>([]);
  readonly busy = signal(false);
  readonly error = signal<string | null>(null);
  readonly ending = signal<string | null>(null);
  lastDay = '';

  readonly form = this.fb.nonNullable.group({
    doctorId: ['', Validators.required],
    departmentId: ['', Validators.required],
    day: ['MONDAY' as Weekday, Validators.required],
    startTime: ['08:00', Validators.required],
    endTime: ['12:00', Validators.required],
    slotMinutes: [15, [Validators.required, Validators.min(5), Validators.max(240)]],
    room: [''],
    validFrom: ['', Validators.required],
    validTo: ['']
  });

  ngOnInit(): void {
    this.api.doctors().subscribe({
      next: (d) => { this.doctors.set(d); if (d.length && !this.form.value.doctorId) this.form.patchValue({ doctorId: d[0].id }); },
      error: (e) => this.error.set(refusal(e))
    });
    this.api.clinics().subscribe({
      next: (c) => { this.clinics.set(c); if (c.length && !this.form.value.departmentId) this.form.patchValue({ departmentId: c[0].id }); },
      error: (e) => this.error.set(refusal(e))
    });
    this.load();
  }

  create(): void {
    const v = this.form.getRawValue();
    const request: CreateSchedule = {
      ...v,
      room: v.room.trim() || undefined,
      validTo: v.validTo || undefined
    };
    this.busy.set(true);
    this.error.set(null);
    this.api.createSchedule(request).subscribe({
      next: () => { this.busy.set(false); this.form.patchValue({ room: '', validTo: '' }); this.load(); },
      error: (e) => { this.busy.set(false); this.error.set(refusal(e)); }
    });
  }

  end(s: Schedule): void {
    this.busy.set(true);
    this.error.set(null);
    this.api.endSchedule(s.id, this.lastDay).subscribe({
      next: () => { this.busy.set(false); this.ending.set(null); this.load(); },
      error: (e) => { this.busy.set(false); this.error.set(refusal(e)); }
    });
  }

  private load(): void {
    this.api.schedules().subscribe({ next: (s) => this.schedules.set(s), error: (e) => this.error.set(refusal(e)) });
  }
}
