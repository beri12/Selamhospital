import { CommonModule } from '@angular/common';
import { ChangeDetectionStrategy, Component, computed, DestroyRef, inject, OnInit, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { Observable, Subject, Subscription, debounceTime, interval } from 'rxjs';
import { AuthService } from '../../core/auth/auth.service';
import { Board, Clinic, PatientSummary, Ticket, TriageLevel, clockTime, words } from '../appointments/appointment.models';
import { AppointmentService, refusal } from '../appointments/appointment.service';
import { QueueStreamService } from '../appointments/queue-stream.service';
import { PatientService } from './patient.service';
import { Patient } from '../../shared/models/api.models';

const CLINIC_KEY = 'selam.queue.clinic';
const ROOM_KEY = 'selam.queue.room';

const TRIAGE_STYLE: Record<TriageLevel, string> = {
  RED: 'bg-[#C0392B] text-white',
  ORANGE: 'bg-[#E67E22] text-white',
  YELLOW: 'bg-[#F4D03F] text-ink',
  GREEN: 'bg-[#27AE60] text-white',
  BLUE: 'bg-[#2E86C1] text-white'
};

/**
 * One clinic's queue for today, as the appointment service holds it: triage
 * first, then arrival. The live stream only says the queue moved; the board is
 * then fetched again, so every row passes the same access checks. A poll every
 * 30 seconds covers a dropped stream and a second server instance.
 */
@Component({
    changeDetection: ChangeDetectionStrategy.Eager,
    selector: 'selam-queue-board',
    imports: [CommonModule, FormsModule, RouterLink],
    template: `
    <div class="flex flex-col gap-5 max-w-6xl">
      <div class="flex flex-wrap items-end gap-3">
        <h1 class="font-display text-2xl font-bold mr-auto">Queue</h1>
        <label class="flex flex-col gap-1.5">
          <span class="text-xs font-semibold text-slate">Clinic</span>
          <select [ngModel]="clinicId()" (ngModelChange)="chooseClinic($event)" name="clinic"
                  class="min-h-[40px] px-2.5 border border-line rounded-field text-sm min-w-[220px]">
            <option [ngValue]="null" disabled>Choose a clinic</option>
            @for (c of clinics(); track c.id) { <option [ngValue]="c.id">{{ c.name }}</option> }
          </select>
        </label>
        @if (canCall) {
          <label class="flex flex-col gap-1.5">
            <span class="text-xs font-semibold text-slate">My room</span>
            <input [ngModel]="room()" (ngModelChange)="setRoom($event)" name="room" maxlength="60"
                   class="min-h-[40px] px-3 border border-line rounded-field text-sm w-32" />
          </label>
        }
        <span role="status" class="text-xs font-semibold px-2.5 py-1 rounded-full"
              [class]="live() ? 'bg-brand-soft text-brand-deep' : 'bg-warning-soft text-caution'">
          {{ live() ? 'Live' : 'Reconnecting, refreshing every 30 s' }}
        </span>
      </div>

      @if (error()) {
        <p role="alert" class="text-sm text-critical bg-danger-soft border border-danger/30 rounded-field px-3 py-2">{{ error() }}</p>
      }

      @if (clinics().length === 0 && loaded()) {
        <p class="text-sm text-slate">This facility has no active clinical departments. An administrator adds them under Organisation.</p>
      }

      @if (board(); as b) {
        <div class="flex flex-wrap items-center gap-3">
          <span class="text-sm text-slate">{{ waiting() }} waiting · {{ b.servedToday }} seen today</span>
          <div class="flex-1"></div>
          @if (canCall) {
            <button type="button" (click)="callNext()" [disabled]="busy() || waiting() === 0"
                    class="min-h-[40px] px-4 rounded-control bg-brand text-white text-sm font-bold disabled:opacity-60">
              Call next patient
            </button>
          }
        </div>

        @if (canManage) {
          <form (ngSubmit)="findWalkIn()" class="bg-white border border-line rounded-card p-4 flex flex-col gap-3">
            <div class="flex flex-wrap items-end gap-3">
              <label class="flex flex-col gap-1.5 flex-1 min-w-[240px]">
                <span class="text-xs font-semibold text-slate">Add a walk-in: name, phone or MRN</span>
                <input [(ngModel)]="walkInTerm" name="walkInTerm" class="min-h-[40px] px-3 border border-line rounded-field text-sm" />
              </label>
              <button type="submit" [disabled]="busy() || walkInTerm.trim().length < 2"
                      class="min-h-[40px] px-4 rounded-control border border-line text-sm font-semibold disabled:opacity-60">Find</button>
            </div>
            @if (walkInSearched() && walkInMatches().length === 0) {
              <p class="text-sm text-slate">No registered patient matches. Register the patient first.</p>
            }
            @for (p of walkInMatches(); track p.id) {
              <div class="flex items-center gap-3 border-t border-line pt-2 text-sm">
                <span class="font-semibold">{{ p.fullName }}</span>
                <span class="text-slate">{{ mrnOf(p) }} · {{ words(p.sex) }}{{ p.ageYears != null ? ' · ' + p.ageYears + ' y' : '' }}</span>
                <div class="flex-1"></div>
                <button type="button" (click)="addWalkIn(p)" [disabled]="busy()"
                        class="min-h-[34px] px-3 rounded-field bg-brand text-white text-xs font-bold disabled:opacity-60">Add to queue</button>
              </div>
            }
          </form>
        }

        @if (b.tickets.length === 0) {
          <p class="text-sm text-slate bg-white border border-line rounded-card p-6">Nobody is in this queue.</p>
        } @else {
          <div class="bg-white border border-line rounded-card overflow-x-auto">
            <table class="w-full min-w-[820px] text-sm border-collapse">
              <thead>
                <tr class="text-left text-xs text-mute border-b border-line">
                  <th class="py-2 px-3">Ticket</th><th class="py-2 px-3">Patient</th><th class="py-2 px-3">Triage</th>
                  <th class="py-2 px-3">Status</th><th class="py-2 px-3">Arrived</th><th class="py-2 px-3">Booked</th>
                  <th class="py-2 px-3"></th>
                </tr>
              </thead>
              <tbody>
                @for (t of b.tickets; track t.id) {
                  <tr class="border-b border-line align-middle">
                    <td class="py-2 px-3 font-bold tabular-nums">{{ t.number }}</td>
                    <td class="py-2 px-3">
                      @if (patient(t); as p) {
                        @if (p.restricted) { <span class="text-slate italic">Restricted record</span> }
                        @else {
                          <span class="font-semibold">{{ p.fullName }}</span>
                          <span class="block text-xs text-slate">{{ p.medicalRecordNumber }}{{ p.ageYears != null ? ' · ' + p.ageYears + ' y' : '' }}</span>
                        }
                      } @else { <span class="text-mute">…</span> }
                    </td>
                    <td class="py-2 px-3">
                      @if (t.triageLevel) {
                        <span class="text-xs font-bold px-2 py-0.5 rounded-full" [class]="triageStyle(t.triageLevel)">{{ words(t.triageLevel) }}</span>
                      } @else { <span class="text-xs text-mute">Not triaged</span> }
                      @if (canTriage && (t.status === 'WAITING' || t.status === 'CALLED')) {
                        <a routerLink="/triage" [queryParams]="triageParams(t)" [attr.aria-label]="'Triage ticket ' + t.number"
                           class="block mt-1 text-xs font-semibold text-brand-deep underline">{{ t.triageLevel ? 'Reassess' : 'Triage' }}</a>
                      }
                    </td>
                    <td class="py-2 px-3">{{ words(t.status) }}{{ t.room ? ' · ' + t.room : '' }}</td>
                    <td class="py-2 px-3 tabular-nums">{{ time(t.issuedAt) }}</td>
                    <td class="py-2 px-3 tabular-nums">
                      {{ t.scheduledStart ? time(t.scheduledStart) : 'Walk-in' }}
                      @if (t.doctorName) { <span class="block text-xs text-slate">{{ t.doctorName }}</span> }
                    </td>
                    <td class="py-2 px-3">
                      <div class="flex gap-2 justify-end">
                        @if (canCall && (t.status === 'WAITING' || t.status === 'CALLED')) {
                          <button type="button" (click)="act(t, 'call')" [disabled]="busy()" class="min-h-[34px] px-3 rounded-field border border-line text-xs font-semibold disabled:opacity-60">{{ t.status === 'CALLED' ? 'Call again' : 'Call' }}</button>
                        }
                        @if (canCall && t.status === 'CALLED') {
                          <button type="button" (click)="act(t, 'start')" [disabled]="busy()" class="min-h-[34px] px-3 rounded-field border border-line text-xs font-semibold disabled:opacity-60">In room</button>
                        }
                        @if (canConsult && (t.status === 'CALLED' || t.status === 'IN_ROOM')) {
                          <a routerLink="/consultation" [queryParams]="triageParams(t)" [attr.aria-label]="'Consult ticket ' + t.number"
                             class="min-h-[34px] px-3 inline-flex items-center rounded-field bg-brand text-white text-xs font-bold">Consult</a>
                        }
                        @if (canCall && t.status === 'IN_ROOM') {
                          <button type="button" (click)="act(t, 'complete')" [disabled]="busy()" class="min-h-[34px] px-3 rounded-field border border-line text-xs font-semibold disabled:opacity-60">Finished</button>
                        }
                        @if ((canCall || canManage) && (t.status === 'WAITING' || t.status === 'CALLED')) {
                          <button type="button" (click)="act(t, 'abandon')" [disabled]="busy()" class="min-h-[34px] px-3 rounded-field border border-line text-xs font-semibold disabled:opacity-60 text-slate">Left</button>
                        }
                      </div>
                    </td>
                  </tr>
                }
              </tbody>
            </table>
          </div>
        }
      }
    </div>
  `
})
export class QueueBoardComponent implements OnInit {
  private readonly api = inject(AppointmentService);
  private readonly stream = inject(QueueStreamService);
  private readonly patientsApi = inject(PatientService);
  private readonly auth = inject(AuthService);
  private readonly destroyRef = inject(DestroyRef);

  readonly canCall = this.auth.hasPermission('queue.call');
  readonly canManage = this.auth.hasPermission('queue.manage');
  readonly canTriage = this.auth.hasPermission('triage.record');
  readonly canConsult = this.auth.hasPermission('encounter.sign');
  readonly words = words;

  readonly clinics = signal<Clinic[]>([]);
  readonly clinicId = signal<string | null>(null);
  readonly board = signal<Board | null>(null);
  readonly names = signal<Map<string, PatientSummary>>(new Map());
  readonly room = signal(localStorage.getItem(ROOM_KEY) ?? '');
  readonly live = signal(false);
  readonly busy = signal(false);
  readonly loaded = signal(false);
  readonly error = signal<string | null>(null);
  readonly waiting = computed(() => this.board()?.tickets.filter((t) => t.status === 'WAITING').length ?? 0);

  walkInTerm = '';
  readonly walkInMatches = signal<Patient[]>([]);
  readonly walkInSearched = signal(false);

  private readonly reloads = new Subject<void>();
  private watching: Subscription | null = null;

  ngOnInit(): void {
    this.reloads.pipe(debounceTime(250), takeUntilDestroyed(this.destroyRef)).subscribe(() => this.load());
    interval(30_000).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(() => this.reloads.next());
    this.destroyRef.onDestroy(() => this.watching?.unsubscribe());

    this.api.clinics().subscribe({
      next: (list) => {
        this.clinics.set(list);
        this.loaded.set(true);
        const saved = localStorage.getItem(CLINIC_KEY);
        const pick = list.find((c) => c.id === saved) ?? (list.length === 1 ? list[0] : undefined);
        if (pick) this.chooseClinic(pick.id);
      },
      error: (e) => { this.loaded.set(true); this.error.set(refusal(e)); }
    });
  }

  chooseClinic(id: string): void {
    this.clinicId.set(id);
    localStorage.setItem(CLINIC_KEY, id);
    this.board.set(null);
    this.watching?.unsubscribe();
    this.live.set(false);
    this.watching = this.stream.watch(id).subscribe((state) => {
      this.live.set(state !== 'down');
      if (state !== 'down') this.reloads.next();
    });
    this.load();
  }

  setRoom(room: string): void {
    this.room.set(room);
    localStorage.setItem(ROOM_KEY, room);
  }

  patient(t: Ticket): PatientSummary | undefined { return this.names().get(t.patientId); }
  triageStyle(level: TriageLevel): string { return TRIAGE_STYLE[level]; }
  time(instant: string): string { return clockTime(instant, this.board()?.timeZone); }
  mrnOf(p: Patient): string { return p.identifiers.find((i) => i.type === 'MRN')?.value ?? ''; }

  callNext(): void {
    const id = this.clinicId();
    if (id) this.run(this.api.callNext(id, this.room()));
  }

  act(t: Ticket, action: 'call' | 'start' | 'complete' | 'abandon'): void {
    const request = action === 'call' ? this.api.call(t.id, this.room()) : this.api[action](t.id);
    this.run(request);
  }

  triageParams(t: Ticket): Record<string, string> {
    const params: Record<string, string> = { patient: t.patientId, ticket: t.id, number: t.number };
    if (t.appointmentId) params['appointment'] = t.appointmentId;
    return params;
  }

  findWalkIn(): void {
    const term = this.walkInTerm.trim();
    if (term.length < 2) return;
    this.patientsApi.search(term, 0, 8).subscribe({
      next: (page) => { this.walkInMatches.set(page.items); this.walkInSearched.set(true); },
      error: (e) => this.error.set(refusal(e))
    });
  }

  addWalkIn(p: Patient): void {
    const id = this.clinicId();
    if (!id) return;
    this.run(this.api.walkIn(id, p.id), () => {
      this.walkInMatches.set([]);
      this.walkInSearched.set(false);
      this.walkInTerm = '';
    });
  }

  private run(request: Observable<Ticket>, after?: () => void): void {
    this.busy.set(true);
    this.error.set(null);
    request.subscribe({
      next: () => { this.busy.set(false); after?.(); this.load(); },
      error: (e) => { this.busy.set(false); this.error.set(refusal(e)); this.load(); }
    });
  }

  private load(): void {
    const id = this.clinicId();
    if (!id) return;
    this.api.board(id).subscribe({
      next: (b) => {
        if (b.departmentId !== this.clinicId()) return;
        this.board.set(b);
        const missing = b.tickets.map((t) => t.patientId).filter((p) => !this.names().has(p));
        if (missing.length > 0) {
          this.api.patients(missing).subscribe({
            next: (found) => this.names.update((m) => new Map([...m, ...found])),
            error: () => this.error.set('Patient names could not be loaded. The queue is still correct.')
          });
        }
      },
      error: (e) => this.error.set(refusal(e))
    });
  }
}
