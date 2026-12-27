import { NgTemplateOutlet } from '@angular/common';
import { ChangeDetectionStrategy, Component, computed, inject, OnInit, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { Observable } from 'rxjs';
import { AuthService } from '../../core/auth/auth.service';
import { addDays } from '../../core/work/dates';
import { WorkService } from '../../core/work/work.service';
import { dayAndTime } from '../appointments/appointment.models';
import { AppointmentService, refusal } from '../appointments/appointment.service';
import { refusalCode } from '../clinical/consultation.service';
import {
  ByWhom, dateText, entryText, Goal, GOAL_TEXT, kindLabel, KINDS, Plan, PLAN_TEXT, reviewDue, reviewText, Step, STEP_TEXT, StepKind, WHO, whoLabel
} from './plan.models';
import { PlanService } from './plan.service';

type Panel = 'progress' | 'review' | 'close' | 'take-over' | 'goal' | 'step';

/** One treatment plan: goals, steps, progress and reviews. Doctors change it; nurses report on it. */
@Component({
  changeDetection: ChangeDetectionStrategy.Eager,
  selector: 'selam-plan',
  imports: [FormsModule, NgTemplateOutlet, RouterLink],
  template: `
    @if (error()) { <p role="alert" class="mb-4 text-sm text-critical">{{ error() }}</p> }
    @if (blocked()) {
      <p class="text-sm text-slate">This plan opens to the clinicians caring for the patient. Find the patient under
        <a routerLink="/patients" class="underline text-brand-deep">Patients</a> to open it in an emergency.</p>
    }
    @if (plan(); as p) {
      <div class="max-w-5xl flex flex-col gap-5 text-sm">
        <header class="bg-white border border-line rounded-card p-5 flex flex-col gap-3">
          <div class="flex flex-wrap items-start gap-3">
            <div class="mr-auto">
              <h1 class="font-display text-2xl font-bold">{{ p.problem }}</h1>
              <p class="text-slate">Treatment plan for <a [routerLink]="['/patients', p.patientId]" class="underline text-brand-deep">{{ patientName() }}</a></p>
            </div>
            <span class="text-xs font-bold px-2 py-1 rounded-md" [class]="p.status === 'STOPPED' ? 'bg-canvas text-slate' : 'bg-teal-soft text-teal-deep'">{{ planText[p.status] }}</span>
            @if (p.status === 'ACTIVE') {
              <span class="text-xs font-bold px-2 py-1 rounded-md tabular-nums" [class]="due(p) ? 'bg-warning-soft text-caution' : 'bg-canvas text-slate'">{{ review(p) }}</span>
            }
          </div>
          <p class="text-slate">Led by {{ p.leadName }}. Started {{ when(p.startedAt) }} by {{ p.startedByName }}.
            @if (p.encounterId && canDocument) { <a [routerLink]="['/consultation', p.encounterId]" class="underline text-brand-deep">Open that consultation</a> }</p>
          @if (p.outcome) { <p><span class="font-semibold">{{ planText[p.status] }} {{ when(p.closedAt!) }} by {{ p.closedByName }}:</span> {{ p.outcome }}</p> }
          @if (p.status === 'ACTIVE') {
            <div class="flex flex-wrap gap-2">
              <button type="button" [class]="button" (click)="show('progress')">Add progress</button>
              @if (doctor) {
                <button type="button" [class]="button" (click)="show('review')">Review</button>
                @if (p.leadId === me) { <button type="button" [class]="button" (click)="show('close')">Close the plan</button> }
                @else { <button type="button" [class]="button" (click)="show('take-over')">Take over</button> }
              }
            </div>
            @switch (panel()) {
              @case ('progress') {
                <form class="flex flex-col gap-2" (ngSubmit)="run(api.progress(p.id, note.trim()))" aria-label="Add progress">
                  <ng-container *ngTemplateOutlet="noteBox; context: { $implicit: 'How is it going?' }" />
                  <ng-container *ngTemplateOutlet="buttons; context: { $implicit: 'Save progress', ready: note.trim() }" />
                </form>
              }
              @case ('review') {
                <form class="flex flex-col gap-2" (ngSubmit)="run(api.review(p.id, note.trim(), nextReview))" aria-label="Review">
                  <ng-container *ngTemplateOutlet="noteBox; context: { $implicit: 'What did the review find?' }" />
                  <label class="flex flex-col gap-1 self-start">Next review
                    <input name="nextReview" type="date" [(ngModel)]="nextReview" [min]="work.today()" [max]="latest()" class="px-3 min-h-[42px] border border-line rounded-field" />
                  </label>
                  <ng-container *ngTemplateOutlet="buttons; context: { $implicit: 'Save review', ready: note.trim() && nextReview }" />
                </form>
              }
              @case ('close') {
                <form class="flex flex-col gap-2" (ngSubmit)="run(api.close(p.id, result, note.trim()))" aria-label="Close the plan">
                  <fieldset class="flex flex-wrap gap-4">
                    <legend class="mb-1">How did it end?</legend>
                    <label class="flex items-center gap-2"><input type="radio" name="result" value="COMPLETED" [(ngModel)]="result" /> Completed</label>
                    <label class="flex items-center gap-2"><input type="radio" name="result" value="STOPPED" [(ngModel)]="result" /> Stopped early</label>
                  </fieldset>
                  @if (result === 'COMPLETED' && openGoals(p)) { <p class="text-caution">Say of each goal whether it was met first.</p> }
                  <ng-container *ngTemplateOutlet="noteBox; context: { $implicit: 'Outcome' }" />
                  <ng-container *ngTemplateOutlet="buttons; context: { $implicit: 'Close the plan for good', ready: note.trim() && !(result === 'COMPLETED' && openGoals(p)) }" />
                </form>
              }
              @case ('take-over') {
                <form class="flex flex-col gap-2" (ngSubmit)="run(api.takeOver(p.id, note.trim()))" aria-label="Take over">
                  <ng-container *ngTemplateOutlet="noteBox; context: { $implicit: 'Why are you taking it over?' }" />
                  <ng-container *ngTemplateOutlet="buttons; context: { $implicit: 'Lead this plan', ready: note.trim() }" />
                </form>
              }
            }
          }
        </header>

        <section class="bg-white border border-line rounded-card p-5 flex flex-col gap-2" aria-label="Goals">
          <div class="flex items-center"><h2 class="text-[15px] font-bold mr-auto">Goals</h2>
            @if (editable(p)) { <button type="button" class="text-brand-deep font-semibold" (click)="show('goal')">Add a goal</button> }</div>
          @if (panel() === 'goal') {
            <form class="flex flex-wrap items-end gap-3 pb-2" (ngSubmit)="run(api.addGoal(p.id, { description: text.trim(), targetOn: target || undefined }))" aria-label="Add a goal">
              <label class="flex flex-col gap-1 flex-[3_1_280px]">Goal<input name="text" [(ngModel)]="text" maxlength="300" class="px-3 min-h-[42px] border border-line rounded-field" /></label>
              <label class="flex flex-col gap-1">By (optional)<input name="target" type="date" [(ngModel)]="target" class="px-3 min-h-[42px] border border-line rounded-field" /></label>
              <ng-container *ngTemplateOutlet="buttons; context: { $implicit: 'Save goal', ready: text.trim() }" />
            </form>
          }
          @for (g of p.goals; track g.id) {
            <article class="py-2.5 border-t border-line flex flex-wrap items-center gap-x-4 gap-y-2" [attr.aria-label]="g.description">
              <span class="mr-auto"><span class="font-semibold">{{ g.description }}</span>
                @if (g.targetOn) { <span class="text-slate tabular-nums"> · by {{ date(g.targetOn) }}</span> }
                @if (g.settledAt) { <span class="block text-xs text-mute">{{ g.settledByName }}, {{ when(g.settledAt) }}</span> }</span>
              <span class="text-xs font-bold px-2 py-1 rounded-md" [class]="tone(g.status)">{{ goalText[g.status] }}</span>
              @if (editable(p) && g.status === 'OPEN') {
                <button type="button" [class]="button" [disabled]="busy()" (click)="run(api.settleGoal(p.id, g.id, 'MET'))">Met</button>
                <button type="button" [class]="button" (click)="ask(g, 'NOT_MET')">Not met</button>
                <button type="button" class="text-slate underline" (click)="ask(g, 'DROPPED')">Drop</button>
              }
              @if (asked()?.id === g.id) {
                <form class="w-full flex flex-col gap-2" (ngSubmit)="run(api.settleGoal(p.id, g.id, asked()!.result, note.trim()))">
                  <ng-container *ngTemplateOutlet="noteBox; context: { $implicit: asked()!.result === 'DROPPED' ? 'Why is it dropped?' : 'Why was it not met?' }" />
                  <ng-container *ngTemplateOutlet="buttons; context: { $implicit: 'Save', ready: note.trim() }" />
                </form>
              }
            </article>
          }
        </section>

        <section class="bg-white border border-line rounded-card p-5 flex flex-col gap-2" aria-label="Steps">
          <div class="flex items-center"><h2 class="text-[15px] font-bold mr-auto">Steps</h2>
            @if (editable(p)) { <button type="button" class="text-brand-deep font-semibold" (click)="show('step')">Add a step</button> }</div>
          @if (panel() === 'step') {
            <form class="flex flex-wrap items-end gap-3 pb-2" (ngSubmit)="run(api.addStep(p.id, { kind, description: text.trim(), howOften: often.trim() || undefined, byWhom }))" aria-label="Add a step">
              <label class="flex flex-col gap-1">Kind<select name="kind" [(ngModel)]="kind" class="px-3 min-h-[42px] border border-line rounded-field">
                @for (k of kinds; track k.value) { <option [value]="k.value">{{ k.label }}</option> }</select></label>
              <label class="flex flex-col gap-1 flex-[3_1_220px]">What<input name="text" [(ngModel)]="text" maxlength="300" class="px-3 min-h-[42px] border border-line rounded-field" /></label>
              <label class="flex flex-col gap-1">How often (optional)<input name="often" [(ngModel)]="often" maxlength="120" class="px-3 min-h-[42px] border border-line rounded-field" /></label>
              <label class="flex flex-col gap-1">Who<select name="who" [(ngModel)]="byWhom" class="px-3 min-h-[42px] border border-line rounded-field">
                @for (w of who; track w.value) { <option [value]="w.value">{{ w.label }}</option> }</select></label>
              <ng-container *ngTemplateOutlet="buttons; context: { $implicit: 'Save step', ready: text.trim() }" />
            </form>
          }
          @for (s of p.steps; track s.id) {
            <article class="py-2.5 border-t border-line flex flex-wrap items-center gap-x-4 gap-y-2" [attr.aria-label]="s.description">
              <span class="mr-auto"><span class="font-semibold">{{ s.description }}</span>
                <span class="text-slate"> · {{ kindLabel(s.kind) }}{{ s.howOften ? ' · ' + s.howOften : '' }} · {{ whoLabel(s.byWhom) }}</span>
                @if (s.settledAt) { <span class="block text-xs text-mute">{{ s.settledByName }}, {{ when(s.settledAt) }}</span> }</span>
              <span class="text-xs font-bold px-2 py-1 rounded-md" [class]="tone(s.status)">{{ stepText[s.status] }}</span>
              @if (p.status === 'ACTIVE' && s.status === 'ACTIVE') {
                <button type="button" [class]="button" [disabled]="busy()" (click)="run(api.settleStep(p.id, s.id, 'DONE'))">Done</button>
                @if (doctor) { <button type="button" class="text-slate underline" (click)="ask(s, 'STOPPED')">Stop</button> }
              }
              @if (asked()?.id === s.id) {
                <form class="w-full flex flex-col gap-2" (ngSubmit)="run(api.settleStep(p.id, s.id, 'STOPPED', note.trim()))">
                  <ng-container *ngTemplateOutlet="noteBox; context: { $implicit: 'Why is it stopped?' }" />
                  <ng-container *ngTemplateOutlet="buttons; context: { $implicit: 'Save', ready: note.trim() }" />
                </form>
              }
            </article>
          }
        </section>

        <section class="bg-white border border-line rounded-card p-5" aria-label="History">
          <h2 class="text-[15px] font-bold mb-2">Progress and history</h2>
          <ol>
            @for (e of p.entries; track $index) {
              <li class="py-2.5 border-t border-line">
                <span class="font-semibold">{{ entry(e) }}</span>
                @if (e.note) { <p class="whitespace-pre-line">{{ e.note }}</p> }
                <span class="block text-xs text-mute tabular-nums">{{ e.byName }}, {{ when(e.at) }}@if (e.reviewOn) { · next review {{ date(e.reviewOn) }} }</span>
              </li>
            }
          </ol>
        </section>
      </div>
    } @else if (!error() && !blocked()) { <p class="text-sm text-mute">Loading…</p> }

    <ng-template #noteBox let-label>
      <label class="flex flex-col gap-1">{{ label }}
        <textarea name="note" [(ngModel)]="note" rows="3" maxlength="2000" class="px-3 py-2 border border-line rounded-field"></textarea>
      </label>
    </ng-template>
    <ng-template #buttons let-label let-ready="ready">
      <div class="flex items-center gap-4">
        <button type="submit" [disabled]="busy() || !ready" class="min-h-[42px] px-4 rounded-field bg-brand text-white font-bold disabled:opacity-50">{{ label }}</button>
        <button type="button" class="text-slate underline" (click)="reset()">Cancel</button>
      </div>
    </ng-template>
  `
})
export class PlanComponent implements OnInit {
  readonly api = inject(PlanService);
  readonly work = inject(WorkService);
  private readonly auth = inject(AuthService);
  private readonly patients = inject(AppointmentService);
  private readonly id = inject(ActivatedRoute).snapshot.paramMap.get('id')!;

  readonly doctor = this.auth.hasPermission('encounter.sign');
  readonly canDocument = this.auth.hasPermission('encounter.document');
  readonly me = this.auth.currentUser()?.userId;
  readonly button = 'min-h-[36px] px-3 rounded-field border border-line font-semibold hover:bg-canvas disabled:opacity-50';
  readonly kinds = KINDS;
  readonly who = WHO;
  readonly planText = PLAN_TEXT;
  readonly goalText = GOAL_TEXT;
  readonly stepText = STEP_TEXT;
  readonly kindLabel = kindLabel;
  readonly whoLabel = whoLabel;
  readonly entry = entryText;
  readonly date = dateText;
  readonly latest = computed(() => addDays(this.work.today(), 365));

  readonly plan = signal<Plan | null>(null);
  readonly patientName = signal('the patient');
  readonly blocked = signal(false);
  readonly error = signal<string | null>(null);
  readonly busy = signal(false);
  /** One form is open at a time, so what is typed can only go to one place. */
  readonly panel = signal<Panel | null>(null);
  readonly asked = signal<{ id: string; result: string } | null>(null);
  note = '';
  text = '';
  target = '';
  often = '';
  nextReview = '';
  result: 'COMPLETED' | 'STOPPED' = 'COMPLETED';
  kind: StepKind = 'TREATMENT';
  byWhom: ByWhom = 'DOCTOR';

  ngOnInit(): void {
    this.api.get(this.id).subscribe({
      next: (p) => {
        this.plan.set(p);
        this.patients.patients([p.patientId]).subscribe({
          next: (m) => this.patientName.set(m.get(p.patientId)?.fullName ?? 'the patient'), error: () => undefined
        });
      },
      error: (err) => refusalCode(err) === 'CARE_RELATIONSHIP_REQUIRED' ? this.blocked.set(true) : this.error.set(refusal(err))
    });
  }

  show(panel: Panel): void {
    this.reset();
    this.panel.set(panel);
  }

  ask(item: Goal | Step, result: string): void {
    this.reset();
    this.asked.set({ id: item.id, result });
  }

  reset(): void {
    this.panel.set(null);
    this.asked.set(null);
    this.note = this.text = this.target = this.often = this.nextReview = '';
    this.result = 'COMPLETED';
    this.kind = 'TREATMENT';
    this.byWhom = 'DOCTOR';
  }

  run(change: Observable<Plan>): void {
    if (this.busy()) return;
    this.busy.set(true);
    this.error.set(null);
    change.subscribe({
      next: (p) => {
        this.busy.set(false);
        this.plan.set(p);
        this.reset();
        this.work.refreshPlans();
      },
      error: (err) => {
        this.busy.set(false);
        this.error.set(refusal(err));
        // Someone else changed it first: show the plan as it stands, and keep what was typed.
        if (['ALREADY_SETTLED', 'PLAN_CLOSED'].includes(refusalCode(err) ?? '')) {
          this.api.get(this.id).subscribe({ next: (p) => this.plan.set(p), error: () => undefined });
        }
      }
    });
  }

  editable(p: Plan): boolean { return this.doctor && p.status === 'ACTIVE'; }
  openGoals(p: Plan): boolean { return p.goals.some((g) => g.status === 'OPEN'); }
  due(p: Plan): boolean { return reviewDue(p, this.work.today()); }
  review(p: Plan): string { return reviewText(p, this.work.today()); }
  when(instant: string): string { return dayAndTime(instant, this.work.zone()); }
  tone(status: string): string {
    return status === 'MET' || status === 'DONE' ? 'bg-teal-soft text-teal-deep'
      : status === 'NOT_MET' ? 'bg-warning-soft text-caution' : 'bg-canvas text-slate';
  }
}
