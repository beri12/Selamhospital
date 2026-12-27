import { format } from '../../core/work/dates';

export type PlanStatus = 'ACTIVE' | 'COMPLETED' | 'STOPPED';
export type GoalStatus = 'OPEN' | 'MET' | 'NOT_MET' | 'DROPPED';
export type StepStatus = 'ACTIVE' | 'DONE' | 'STOPPED';
export type StepKind = 'TREATMENT' | 'MONITORING' | 'THERAPY' | 'EDUCATION' | 'REFERRAL' | 'OTHER';
export type ByWhom = 'DOCTOR' | 'NURSE' | 'PATIENT' | 'OTHER';

export interface PlanSummary {
  id: string;
  patientId: string;
  problem: string;
  status: PlanStatus;
  leadId: string;
  leadName?: string;
  /** A date, YYYY-MM-DD. */
  reviewOn: string;
  startedAt: string;
  closedAt?: string;
  /** Goals not dropped. */
  goals: number;
  goalsMet: number;
}
export interface Goal { id: string; description: string; targetOn?: string; status: GoalStatus; settledByName?: string; settledAt?: string; }
export interface Step {
  id: string; kind: StepKind; description: string; howOften?: string; byWhom: ByWhom; status: StepStatus; settledByName?: string; settledAt?: string;
}
export interface PlanEntry { action: string; subject?: string; note?: string; reviewOn?: string; byName?: string; at: string; }
export interface Plan {
  id: string; patientId: string; encounterId?: string; problem: string; status: PlanStatus; leadId: string; leadName?: string;
  reviewOn: string; startedByName?: string; startedAt: string; closedByName?: string; closedAt?: string; outcome?: string;
  goals: Goal[]; steps: Step[]; entries: PlanEntry[];
}
export interface NewGoal { description: string; targetOn?: string; }
export interface NewStep { kind: StepKind; description: string; howOften?: string; byWhom: ByWhom; }
export interface StartPlan { patientId: string; encounterId?: string; problem: string; reviewOn: string; goals: NewGoal[]; steps: NewStep[]; }

export const KINDS: Array<{ value: StepKind; label: string }> = [
  { value: 'TREATMENT', label: 'Treatment' }, { value: 'MONITORING', label: 'Monitoring' }, { value: 'THERAPY', label: 'Therapy' },
  { value: 'EDUCATION', label: 'Advice and education' }, { value: 'REFERRAL', label: 'Referral' }, { value: 'OTHER', label: 'Other' }
];
export const WHO: Array<{ value: ByWhom; label: string }> = [
  { value: 'DOCTOR', label: 'Doctor' }, { value: 'NURSE', label: 'Nurse' }, { value: 'PATIENT', label: 'Patient or family' }, { value: 'OTHER', label: 'Someone else' }
];
export const kindLabel = (k: StepKind) => KINDS.find((x) => x.value === k)?.label ?? k;
export const whoLabel = (w: ByWhom) => WHO.find((x) => x.value === w)?.label ?? w;

export const GOAL_TEXT: Record<GoalStatus, string> = { OPEN: 'Open', MET: 'Met', NOT_MET: 'Not met', DROPPED: 'Dropped' };
export const STEP_TEXT: Record<StepStatus, string> = { ACTIVE: 'Ongoing', DONE: 'Done', STOPPED: 'Stopped' };
export const PLAN_TEXT: Record<PlanStatus, string> = { ACTIVE: 'Active', COMPLETED: 'Completed', STOPPED: 'Stopped' };

const ACTIONS: Record<string, string> = {
  STARTED: 'Plan started', PROGRESS: 'Progress', REVIEWED: 'Reviewed', GOAL_ADDED: 'Goal added', GOAL_MET: 'Goal met',
  GOAL_NOT_MET: 'Goal not met', GOAL_DROPPED: 'Goal dropped', STEP_ADDED: 'Step added', STEP_DONE: 'Step done',
  STEP_STOPPED: 'Step stopped', TAKEN_OVER: 'Taken over', COMPLETED: 'Plan completed', STOPPED: 'Plan stopped'
};

/** "Goal met: Blood pressure below 140/90". */
export function entryText(e: PlanEntry): string {
  const what = ACTIONS[e.action] ?? e.action;
  return e.subject ? `${what}${e.action === 'TAKEN_OVER' ? ' from ' : ': '}${e.subject}` : what;
}

export function dateText(date: string): string {
  return format(date, { day: 'numeric', month: 'short', year: 'numeric' });
}

/** Whether the review date has come. Both are local dates of the branch. */
export function reviewDue(p: { status: PlanStatus; reviewOn: string }, today: string): boolean {
  return p.status === 'ACTIVE' && p.reviewOn <= today;
}

export function reviewText(p: { status: PlanStatus; reviewOn: string }, today: string): string {
  if (p.reviewOn === today) return 'Review due today';
  return `Review ${p.reviewOn < today ? 'was due' : 'on'} ${dateText(p.reviewOn)}`;
}
