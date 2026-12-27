import { CommonModule } from '@angular/common';
import { ChangeDetectionStrategy, Component, inject, OnInit, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { AuthService } from '../../core/auth/auth.service';
import { AppointmentService, refusal } from '../appointments/appointment.service';
import { refusalCode } from '../clinical/consultation.service';
import { CONSCIOUSNESS, MarLine, NOT_GIVEN, Observation, RISK_TEXT, Risk } from './nursing.models';
import { PlansPanelComponent } from '../plans/plans-panel.component';
import { NursingService } from './nursing.service';

interface DoseForm {
  mode: 'GIVEN' | 'NOT_GIVEN';
  doseGiven: string;
  notGivenReason: string;
  note: string;
  allergyOverride: string;
  repeatReason: string;
  key: string;
  needs?: 'ALLERGY_OVERRIDE_REQUIRED' | 'RECENTLY_GIVEN';
}

/**
 * One inpatient's ward chart: observations with their early warning score,
 * and the medication administration record. The score is a prompt to escalate;
 * the nurse's judgement and the facility's escalation policy decide.
 */
@Component({
    changeDetection: ChangeDetectionStrategy.Eager,
    selector: 'selam-ward-chart',
    imports: [CommonModule, FormsModule, RouterLink, PlansPanelComponent],
    template: `
    <div class="flex flex-col gap-5 max-w-5xl">
      <a routerLink="/nursing" class="text-sm text-brand-deep underline">Back to the nursing station</a>
      <h1 class="font-display text-2xl font-bold">{{ patientName() }}</h1>
      @if (error()) { <p role="alert" class="text-sm text-critical">{{ error() }}</p> }
      @if (notice()) { <p role="status" class="text-sm font-semibold" [class.text-critical]="alarm()">{{ notice() }}</p> }

      @if (canObserve) {
        <form class="bg-white border border-line rounded-card p-4 flex flex-wrap items-end gap-3 text-sm" aria-label="New observations"
              (ngSubmit)="record()">
          <h2 class="font-bold w-full">New observations</h2>
          <label class="flex flex-col gap-1">Respiratory rate
            <input name="rr" type="number" [(ngModel)]="obs.respiratoryRate" class="w-24 px-2 py-1 border border-line rounded-field" />
          </label>
          <label class="flex flex-col gap-1">SpO₂ %
            <input name="spo2" type="number" [(ngModel)]="obs.oxygenSaturation" class="w-20 px-2 py-1 border border-line rounded-field" />
          </label>
          <label class="flex flex-col gap-1">Breathing
            <select name="o2" [(ngModel)]="obs.onOxygen" class="px-2 py-1 border border-line rounded-field">
              <option [ngValue]="null">–</option>
              <option [ngValue]="false">Air</option>
              <option [ngValue]="true">Oxygen</option>
            </select>
          </label>
          <label class="flex flex-col gap-1">Systolic BP
            <input name="sbp" type="number" [(ngModel)]="obs.systolicBp" class="w-20 px-2 py-1 border border-line rounded-field" />
          </label>
          <label class="flex flex-col gap-1">Diastolic BP
            <input name="dbp" type="number" [(ngModel)]="obs.diastolicBp" class="w-20 px-2 py-1 border border-line rounded-field" />
          </label>
          <label class="flex flex-col gap-1">Pulse
            <input name="hr" type="number" [(ngModel)]="obs.heartRate" class="w-20 px-2 py-1 border border-line rounded-field" />
          </label>
          <label class="flex flex-col gap-1">Consciousness
            <select name="avpu" [(ngModel)]="obs.consciousness" class="px-2 py-1 border border-line rounded-field">
              <option [ngValue]="null">–</option>
              @for (c of consciousness; track c.value) { <option [ngValue]="c.value">{{ c.label }}</option> }
            </select>
          </label>
          <label class="flex flex-col gap-1">Temperature °C
            <input name="temp" type="number" step="0.1" [(ngModel)]="obs.temperature" class="w-20 px-2 py-1 border border-line rounded-field" />
          </label>
          <label class="flex flex-col gap-1">Pain 0–10
            <input name="pain" type="number" [(ngModel)]="obs.painScore" class="w-16 px-2 py-1 border border-line rounded-field" />
          </label>
          <button type="submit" [disabled]="busy()"
                  class="min-h-[40px] px-4 rounded-field bg-brand text-white font-bold disabled:opacity-50">Record observations</button>
        </form>
      }

      <section class="bg-white border border-line rounded-card p-4 flex flex-col gap-2 text-sm" aria-label="Observations">
        <h2 class="font-bold">Observations, last seven days</h2>
        @if (chart().length === 0) { <p class="text-slate">None recorded.</p> }
        <table class="w-full text-left">
          <thead class="text-slate"><tr><th>Time</th><th>RR</th><th>SpO₂</th><th>BP</th><th>Pulse</th><th>ACVPU</th><th>Temp</th><th>Score</th><th>By</th><th></th></tr></thead>
          <tbody>
            @for (o of chart(); track o.id) {
              <tr [class.line-through]="o.errorReason" [class.text-slate]="o.errorReason" [attr.aria-label]="'Observation at ' + (o.observedAt | date: 'HH:mm')">
                <td>{{ o.observedAt | date: 'd MMM HH:mm' }}</td>
                <td>{{ o.respiratoryRate ?? '' }}</td>
                <td>{{ o.oxygenSaturation ?? '' }}{{ o.onOxygen ? ' on O₂' : '' }}</td>
                <td>{{ o.systolicBp ?? '' }}{{ o.diastolicBp ? '/' + o.diastolicBp : '' }}</td>
                <td>{{ o.heartRate ?? '' }}</td>
                <td>{{ o.consciousness ? o.consciousness.charAt(0) : '' }}</td>
                <td>{{ o.temperature ?? '' }}</td>
                <td class="font-bold" [class.text-critical]="o.risk === 'HIGH' || o.risk === 'MEDIUM'">{{ o.score ?? '–' }} {{ riskText(o.risk) }}</td>
                <td>{{ o.recordedByName }}</td>
                <td>
                  @if (o.errorReason) { <span>In error: {{ o.errorReason }}</span> }
                  @else if (canObserve) {
                    <button type="button" class="text-slate underline" (click)="markObservation(o)">Entered in error</button>
                  }
                </td>
              </tr>
            }
          </tbody>
        </table>
      </section>

      @if (canSeePlans) { <selam-treatment-plans [patientId]="patientId" /> }

      <section class="bg-white border border-line rounded-card p-4 flex flex-col gap-3 text-sm" aria-label="Medication administration record">
        <h2 class="font-bold">Medication administration record</h2>
        @if (mar().length === 0) { <p class="text-slate">No active medication orders for this stay.</p> }
        @for (m of mar(); track m.orderId) {
          <article class="border border-line rounded-field p-3 flex flex-col gap-2" [attr.aria-label]="m.medicineName">
            <div class="flex flex-wrap items-baseline gap-2">
              <span class="font-bold">{{ m.medicineName }}</span>
              @if (m.controlled) { <span class="text-xs font-bold">Controlled</span> }
              <span class="text-slate">{{ m.dose }} {{ m.route }} · {{ m.frequency }}{{ m.durationDays ? ' for ' + m.durationDays + ' days' : '' }} · ordered by {{ m.orderedByName }}</span>
            </div>
            @if (m.instructions) { <p class="text-slate">{{ m.instructions }}</p> }
            @if (m.allergyWarning) { <p class="text-critical font-semibold">{{ m.allergyWarning }}</p> }
            <p class="text-slate">{{ m.lastGivenAt ? 'Last given ' + (m.lastGivenAt | date: 'HH:mm, d MMM') : 'Not given yet this stay' }}</p>
            <ul class="flex flex-col gap-1">
              @for (a of m.administrations; track a.id) {
                <li [class.line-through]="a.errorReason" [class.text-slate]="a.errorReason">
                  {{ a.administeredAt | date: 'd MMM HH:mm' }} ·
                  {{ a.outcome === 'GIVEN' ? 'Given ' + a.doseGiven : 'Not given: ' + notGivenText(a.notGivenReason) }}
                  by {{ a.recordedByName }}
                  @if (a.status === 'WITNESSED') { · witnessed by {{ a.witnessedByName }} }
                  @if (a.status === 'AWAITING_WITNESS' && !a.errorReason) {
                    <span class="font-bold text-caution"> · awaiting a second nurse</span>
                    @if (canAdminister) {
                      <button type="button" class="ml-2 underline text-brand-deep" (click)="witness(a.id)">Witness</button>
                    }
                  }
                  @if (a.allergyOverride) { <span class="block text-critical">Allergy override: {{ a.allergyOverride }}</span> }
                  @if (a.repeatReason) { <span class="block">Repeat: {{ a.repeatReason }}</span> }
                  @if (a.errorReason) { <span> · in error: {{ a.errorReason }}</span> }
                  @else if (canAdminister) {
                    <button type="button" class="ml-2 underline text-slate" (click)="markDose(a.id)">Entered in error</button>
                  }
                </li>
              }
            </ul>
            @if (canAdminister) {
              @if (forms[m.orderId]; as f) {
                <div class="flex flex-wrap items-end gap-3" [attr.aria-label]="'Record a dose of ' + m.medicineName" role="group">
                  @if (f.mode === 'GIVEN') {
                    <label class="flex flex-col gap-1">Dose given
                      <input [name]="'dose-' + m.orderId" [(ngModel)]="f.doseGiven" class="px-2 py-1 border border-line rounded-field w-28" />
                    </label>
                    @if (m.allergyWarning || f.needs === 'ALLERGY_OVERRIDE_REQUIRED') {
                      <label class="flex flex-col gap-1 grow">Why give it despite the allergy
                        <input [name]="'allergy-' + m.orderId" [(ngModel)]="f.allergyOverride" maxlength="500" class="px-2 py-1 border border-line rounded-field" />
                      </label>
                    }
                    @if (f.needs === 'RECENTLY_GIVEN') {
                      <label class="flex flex-col gap-1 grow">Why it is due again
                        <input [name]="'repeat-' + m.orderId" [(ngModel)]="f.repeatReason" maxlength="500" class="px-2 py-1 border border-line rounded-field" />
                      </label>
                    }
                  } @else {
                    <label class="flex flex-col gap-1">Reason
                      <select [name]="'reason-' + m.orderId" [(ngModel)]="f.notGivenReason" class="px-2 py-1 border border-line rounded-field">
                        <option value="">Choose</option>
                        @for (n of notGiven; track n.value) { <option [value]="n.value">{{ n.label }}</option> }
                      </select>
                    </label>
                    <label class="flex flex-col gap-1 grow">Note
                      <input [name]="'note-' + m.orderId" [(ngModel)]="f.note" maxlength="1000" class="px-2 py-1 border border-line rounded-field" />
                    </label>
                  }
                  <button type="button" (click)="submit(m)" [disabled]="busy() || (f.mode === 'NOT_GIVEN' && !f.notGivenReason)"
                          class="min-h-[40px] px-4 rounded-field bg-brand text-white font-bold disabled:opacity-50">
                    {{ f.mode === 'GIVEN' ? 'Record as given' : 'Record as not given' }}
                  </button>
                  <button type="button" class="text-slate underline" (click)="close(m.orderId)">Cancel</button>
                </div>
              } @else {
                <div class="flex gap-2">
                  <button type="button" (click)="open(m, 'GIVEN')"
                          class="min-h-[40px] px-3 rounded-field border border-brand text-brand-deep font-bold">Give</button>
                  <button type="button" (click)="open(m, 'NOT_GIVEN')"
                          class="min-h-[40px] px-3 rounded-field border border-line font-bold">Not given</button>
                </div>
              }
            }
          </article>
        }
      </section>
    </div>
  `
})
export class WardChartComponent implements OnInit {
  private readonly nursing = inject(NursingService);
  private readonly patients = inject(AppointmentService);
  private readonly auth = inject(AuthService);
  private readonly route = inject(ActivatedRoute);

  readonly patientId = this.route.snapshot.paramMap.get('patientId') ?? '';
  readonly canObserve = this.auth.hasPermission('observation.record');
  readonly canSeePlans = this.auth.hasPermission('encounter.document');
  readonly canAdminister = this.auth.hasPermission('medication.administer');
  readonly chart = signal<Observation[]>([]);
  readonly mar = signal<MarLine[]>([]);
  readonly patientName = signal('Patient');
  readonly busy = signal(false);
  readonly error = signal<string | null>(null);
  readonly notice = signal<string | null>(null);
  readonly alarm = signal(false);
  readonly consciousness = CONSCIOUSNESS;
  readonly notGiven = NOT_GIVEN;
  readonly forms: Record<string, DoseForm> = {};
  obs = WardChartComponent.blank();

  static blank() {
    return { respiratoryRate: null as number | null, oxygenSaturation: null as number | null, onOxygen: null as boolean | null,
      systolicBp: null as number | null, diastolicBp: null as number | null, heartRate: null as number | null,
      consciousness: null as string | null, temperature: null as number | null, painScore: null as number | null };
  }

  ngOnInit(): void {
    this.patients.patients([this.patientId]).subscribe({
      next: (m) => {
        const p = m.get(this.patientId);
        this.patientName.set(p?.restricted ? 'Restricted patient' : (p?.fullName ?? 'Patient'));
      },
      error: () => undefined
    });
    this.load();
  }

  load(): void {
    this.nursing.chart(this.patientId).subscribe({ next: (c) => this.chart.set(c), error: (e) => this.error.set(refusal(e)) });
    this.nursing.mar(this.patientId).subscribe({ next: (m) => this.mar.set(m), error: (e) => this.error.set(refusal(e)) });
  }

  riskText(r: Risk): string {
    return RISK_TEXT[r];
  }

  notGivenText(v?: string | null): string {
    return NOT_GIVEN.find((n) => n.value === v)?.label ?? '';
  }

  record(): void {
    this.run(this.nursing.record(this.patientId, { ...this.obs, observedAt: new Date().toISOString() }), (o) => {
      this.obs = WardChartComponent.blank();
      this.alarm.set(o.risk === 'HIGH' || o.risk === 'MEDIUM');
      this.notice.set(o.score == null ? 'Recorded. The set is incomplete, so it is not scored.'
        : `Recorded. Early warning score ${o.score}: ${RISK_TEXT[o.risk]}.` + (this.alarm() ? ' Escalate as the facility\u2019s policy says.' : ''));
      this.load();
    });
  }

  markObservation(o: Observation): void {
    const reason = prompt('Why is this entry in error? (at least ten characters)');
    if (!reason) return;
    this.run(this.nursing.observationInError(o.id, reason), () => this.load());
  }

  open(m: MarLine, mode: 'GIVEN' | 'NOT_GIVEN'): void {
    this.forms[m.orderId] = { mode, doseGiven: m.dose ?? '', notGivenReason: '', note: '', allergyOverride: '', repeatReason: '',
      key: crypto.randomUUID() };
  }

  close(orderId: string): void {
    delete this.forms[orderId];
  }

  submit(m: MarLine): void {
    const f = this.forms[m.orderId];
    const given = f.mode === 'GIVEN';
    this.busy.set(true);
    this.error.set(null);
    this.notice.set(null);
    this.nursing.administer(this.patientId, {
      orderId: m.orderId, idempotencyKey: f.key, outcome: f.mode, administeredAt: new Date().toISOString(),
      doseGiven: given ? f.doseGiven : null, notGivenReason: given ? null : f.notGivenReason, note: f.note || null,
      allergyOverride: given ? (f.allergyOverride || null) : null, repeatReason: given ? (f.repeatReason || null) : null
    }).subscribe({
      next: (a) => {
        this.busy.set(false);
        this.close(m.orderId);
        this.alarm.set(false);
        this.notice.set(a.status === 'AWAITING_WITNESS'
          ? `${m.medicineName} recorded. A second nurse must witness it now.` : `${m.medicineName} recorded.`);
        this.load();
      },
      error: (e) => {
        this.busy.set(false);
        const code = refusalCode(e);
        if (code === 'ALLERGY_OVERRIDE_REQUIRED' || code === 'RECENTLY_GIVEN') f.needs = code;
        // A refused dose was not recorded; a new key keeps the next attempt distinct.
        if ((e as { status?: number })?.status !== 0) f.key = crypto.randomUUID();
        this.error.set(refusal(e));
      }
    });
  }

  witness(id: string): void {
    this.run(this.nursing.witness(id), () => {
      this.notice.set('Witnessed.');
      this.load();
    });
  }

  markDose(id: string): void {
    const reason = prompt('Why is this entry in error? (at least ten characters)');
    if (!reason) return;
    this.run(this.nursing.administrationInError(id, reason), () => this.load());
  }

  private run<T>(call: import('rxjs').Observable<T>, done: (v: T) => void): void {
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
      }
    });
  }
}
