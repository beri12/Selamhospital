import { ChangeDetectionStrategy, Component, inject, Input, OnChanges, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { AuthService } from '../../core/auth/auth.service';
import { WorkService } from '../../core/work/work.service';
import { BreakGlassComponent } from '../access/break-glass.component';
import { CARE_RELATIONSHIP_REQUIRED } from '../access/care-access.service';
import { refusal } from '../appointments/appointment.service';
import { refusalCode } from '../clinical/consultation.service';
import { PLAN_TEXT, PlanSummary, reviewDue, reviewText } from './plan.models';
import { PlanService } from './plan.service';

/** A patient's treatment plans, on the consultation, the ward chart and the patient's record. */
@Component({
  changeDetection: ChangeDetectionStrategy.Eager,
  selector: 'selam-treatment-plans',
  imports: [RouterLink, BreakGlassComponent],
  template: `
    <section class="flex flex-col gap-3 text-sm" [class]="inCard ? 'border-t border-line pt-4' : 'bg-white border border-line rounded-card p-4'" aria-label="Treatment plans">
      <div class="flex flex-wrap items-center gap-3">
        <h2 class="font-bold mr-auto">Treatment plans</h2>
        @if (canWrite && plans()) {
          <a routerLink="/treatment-plans/new" [queryParams]="{ patient: patientId, encounter: encounterId }"
             class="min-h-[34px] px-3 inline-flex items-center rounded-field border border-line text-xs font-semibold">Start a plan</a>
        }
      </div>
      @if (error()) { <p role="alert" class="text-critical">{{ error() }} <button type="button" class="underline" (click)="load()">Try again</button></p> }
      @if (blocked()) {
        @if (asking()) { <selam-break-glass [patientId]="patientId" (opened)="load()" /> }
        @else {
          <p class="text-slate">Plans open to the clinicians caring for the patient.
            <button type="button" class="underline text-brand-deep" (click)="asking.set(true)">Open in an emergency</button></p>
        }
      }
      @if (plans(); as list) {
        @for (p of list; track p.id) {
          <a [routerLink]="['/treatment-plans', p.id]" class="py-2 border-t border-line first-of-type:border-0 flex flex-wrap items-center gap-x-4 gap-y-1 no-underline text-ink hover:bg-canvas">
            <span class="font-semibold">{{ p.problem }}</span>
            <span class="text-slate mr-auto">{{ p.leadName }} · {{ p.goalsMet }} of {{ p.goals }} goals met</span>
            @if (p.status === 'ACTIVE') {
              <span class="text-xs tabular-nums" [class]="due(p) ? 'font-bold text-caution' : 'text-slate'">{{ review(p) }}</span>
            } @else { <span class="text-xs text-slate">{{ statusText[p.status] }}</span> }
          </a>
        } @empty { <p class="text-slate">None at this facility.</p> }
      }
    </section>
  `
})
export class PlansPanelComponent implements OnChanges {
  private readonly api = inject(PlanService);
  private readonly work = inject(WorkService);
  readonly canWrite = inject(AuthService).hasPermission('encounter.sign');
  readonly statusText = PLAN_TEXT;

  @Input({ required: true }) patientId!: string;
  @Input() encounterId?: string;
  /** Set where the panel sits inside another card. */
  @Input() inCard = false;

  readonly plans = signal<PlanSummary[] | null>(null);
  readonly blocked = signal(false);
  readonly asking = signal(false);
  readonly error = signal<string | null>(null);
  private loadedFor: string | null = null;

  ngOnChanges(): void {
    if (this.patientId !== this.loadedFor) {
      this.plans.set(null);
      this.asking.set(false);
      this.load();
    }
  }

  load(): void {
    const patient = this.loadedFor = this.patientId;
    this.error.set(null);
    this.api.ofPatient(patient).subscribe({
      next: (list) => {
        if (patient !== this.patientId) return;
        this.plans.set(list);
        this.blocked.set(false);
      },
      error: (err) => {
        if (patient !== this.patientId) return;
        this.blocked.set(refusalCode(err) === CARE_RELATIONSHIP_REQUIRED);
        if (!this.blocked()) this.error.set(refusal(err));
      }
    });
  }

  due(p: PlanSummary): boolean { return reviewDue(p, this.work.today()); }
  review(p: PlanSummary): string { return reviewText(p, this.work.today()); }
}
