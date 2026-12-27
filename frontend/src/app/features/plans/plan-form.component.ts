import { ChangeDetectionStrategy, Component, inject, OnInit, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { addDays } from '../../core/work/dates';
import { WorkService } from '../../core/work/work.service';
import { BreakGlassComponent } from '../access/break-glass.component';
import { CARE_RELATIONSHIP_REQUIRED } from '../access/care-access.service';
import { AppointmentService, refusal } from '../appointments/appointment.service';
import { refusalCode } from '../clinical/consultation.service';
import { ByWhom, KINDS, StepKind, WHO } from './plan.models';
import { PlanService } from './plan.service';

/** A doctor writes a new plan: the problem, at least one goal and one step, and when to review it. */
@Component({
  changeDetection: ChangeDetectionStrategy.Eager,
  selector: 'selam-plan-form',
  imports: [FormsModule, RouterLink, BreakGlassComponent],
  template: `
    <div class="max-w-4xl flex flex-col gap-5">
      <div>
        <h1 class="font-display text-2xl font-bold">New treatment plan</h1>
        <p class="text-sm text-slate">For {{ patientName() }}. Tests, imaging and medicines are still ordered in the consultation.</p>
      </div>
      @if (!patientId) { <p role="alert" class="text-sm text-critical">Start a plan from a consultation or the patient's record.</p> }
      @if (blocked()) { <selam-break-glass [patientId]="patientId" (opened)="save()" /> }
      @if (patientId) {
        <form class="flex flex-col gap-5 text-sm" (ngSubmit)="save()" aria-label="New treatment plan">
          <section class="bg-white border border-line rounded-card p-5 flex flex-wrap gap-4">
            <label class="flex flex-col gap-1 font-semibold flex-[3_1_320px]">Problem being treated
              <input name="problem" [(ngModel)]="problem" maxlength="200" required class="px-3 min-h-[42px] border border-line rounded-field font-normal" />
            </label>
            <label class="flex flex-col gap-1 font-semibold flex-[1_1_180px]">Review on
              <input name="reviewOn" type="date" [(ngModel)]="reviewOn" [min]="work.today()" [max]="latest()" required class="px-3 min-h-[42px] border border-line rounded-field font-normal" />
            </label>
          </section>

          <section class="bg-white border border-line rounded-card p-5 flex flex-col gap-3" aria-label="Goals">
            <h2 class="text-[15px] font-bold">Goals</h2>
            @for (g of goals; track g; let i = $index) {
              <div class="flex flex-wrap items-end gap-3" role="group" [attr.aria-label]="'Goal ' + (i + 1)">
                <label class="flex flex-col gap-1 flex-[3_1_320px]">Goal
                  <input [name]="'goal' + i" [(ngModel)]="g.description" maxlength="300" placeholder="For example: blood pressure below 140/90" class="px-3 min-h-[42px] border border-line rounded-field" />
                </label>
                <label class="flex flex-col gap-1 flex-[1_1_160px]">By (optional)
                  <input [name]="'target' + i" type="date" [(ngModel)]="g.targetOn" class="px-3 min-h-[42px] border border-line rounded-field" />
                </label>
                @if (goals.length > 1) { <button type="button" class="min-h-[42px] text-slate underline" (click)="goals.splice(i, 1)">Remove goal {{ i + 1 }}</button> }
              </div>
            }
            @if (goals.length < 20) { <button type="button" class="self-start text-brand-deep font-semibold" (click)="addGoal()">Add a goal</button> }
          </section>

          <section class="bg-white border border-line rounded-card p-5 flex flex-col gap-3" aria-label="Steps">
            <h2 class="text-[15px] font-bold">Steps</h2>
            @for (s of steps; track s; let i = $index) {
              <div class="flex flex-wrap items-end gap-3 pb-4 border-b border-line" role="group" [attr.aria-label]="'Step ' + (i + 1)">
                <label class="flex flex-col gap-1">Kind
                  <select [name]="'kind' + i" [(ngModel)]="s.kind" class="px-3 min-h-[42px] border border-line rounded-field">
                    @for (k of kinds; track k.value) { <option [value]="k.value">{{ k.label }}</option> }
                  </select>
                </label>
                <label class="flex flex-col gap-1 flex-[3_1_240px]">What
                  <input [name]="'step' + i" [(ngModel)]="s.description" maxlength="300" class="px-3 min-h-[42px] border border-line rounded-field" />
                </label>
                <label class="flex flex-col gap-1 flex-[1_1_130px]">How often (optional)
                  <input [name]="'often' + i" [(ngModel)]="s.howOften" maxlength="120" class="px-3 min-h-[42px] border border-line rounded-field" />
                </label>
                <label class="flex flex-col gap-1">Who
                  <select [name]="'who' + i" [(ngModel)]="s.byWhom" class="px-3 min-h-[42px] border border-line rounded-field">
                    @for (w of who; track w.value) { <option [value]="w.value">{{ w.label }}</option> }
                  </select>
                </label>
                @if (steps.length > 1) { <button type="button" class="min-h-[42px] text-slate underline" (click)="steps.splice(i, 1)">Remove step {{ i + 1 }}</button> }
              </div>
            }
            @if (steps.length < 20) { <button type="button" class="self-start text-brand-deep font-semibold" (click)="addStep()">Add a step</button> }
          </section>

          @if (error()) { <p role="alert" class="text-critical">{{ error() }}</p> }
          <div class="flex items-center gap-4">
            <button type="submit" [disabled]="busy() || !ready()" class="min-h-[44px] px-5 rounded-field bg-brand text-white font-bold disabled:opacity-50">Start the plan</button>
            <a [routerLink]="encounterId ? ['/consultation', encounterId] : ['/patients', patientId]" class="text-slate underline">Cancel</a>
            @if (!ready()) { <span class="text-slate">A problem, a review date, one goal and one step are needed.</span> }
          </div>
        </form>
      }
    </div>
  `
})
export class PlanFormComponent implements OnInit {
  private readonly api = inject(PlanService);
  private readonly patients = inject(AppointmentService);
  private readonly router = inject(Router);
  private readonly query = inject(ActivatedRoute).snapshot.queryParamMap;
  readonly work = inject(WorkService);
  readonly kinds = KINDS;
  readonly who = WHO;

  readonly patientId = this.query.get('patient') ?? '';
  readonly encounterId = this.query.get('encounter') ?? undefined;
  readonly patientName = signal('this patient');
  readonly busy = signal(false);
  readonly blocked = signal(false);
  readonly error = signal<string | null>(null);
  problem = '';
  reviewOn = '';
  goals = [{ description: '', targetOn: '' }];
  steps: Array<{ kind: StepKind; description: string; howOften: string; byWhom: ByWhom }> =
    [{ kind: 'TREATMENT', description: '', howOften: '', byWhom: 'DOCTOR' }];

  ngOnInit(): void {
    if (!this.patientId) return;
    this.patients.patients([this.patientId]).subscribe({
      next: (m) => this.patientName.set(m.get(this.patientId)?.fullName ?? 'this patient'), error: () => undefined
    });
  }

  latest(): string { return addDays(this.work.today(), 365); }
  addGoal(): void { this.goals.push({ description: '', targetOn: '' }); }
  addStep(): void { this.steps.push({ kind: 'TREATMENT', description: '', howOften: '', byWhom: 'DOCTOR' }); }

  ready(): boolean {
    return !!this.problem.trim() && !!this.reviewOn && this.goals.some((g) => g.description.trim()) && this.steps.some((s) => s.description.trim());
  }

  save(): void {
    if (this.busy() || !this.ready()) return;
    this.busy.set(true);
    this.error.set(null);
    this.api.start({
      patientId: this.patientId, encounterId: this.encounterId, problem: this.problem.trim(), reviewOn: this.reviewOn,
      goals: this.goals.filter((g) => g.description.trim()).map((g) => ({ description: g.description.trim(), targetOn: g.targetOn || undefined })),
      steps: this.steps.filter((s) => s.description.trim()).map((s) => ({ ...s, description: s.description.trim(), howOften: s.howOften.trim() || undefined }))
    }).subscribe({
      next: (p) => {
        this.work.refreshPlans();
        void this.router.navigate(['/treatment-plans', p.id], { replaceUrl: true });
      },
      error: (err) => {
        this.busy.set(false);
        this.blocked.set(refusalCode(err) === CARE_RELATIONSHIP_REQUIRED);
        if (!this.blocked()) this.error.set(refusal(err));
      }
    });
  }
}
