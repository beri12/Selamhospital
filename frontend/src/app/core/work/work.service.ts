import { DestroyRef, Injectable, Signal, computed, effect, inject, signal, untracked } from '@angular/core';
import { Observable, catchError, forkJoin, map, of, switchMap } from 'rxjs';
import { AdmissionRequest, Ward } from '../../features/admission/admission.models';
import { AdmissionService } from '../../features/admission/admission.service';
import { BreakGlassGrant, CareAccessService } from '../../features/access/care-access.service';
import { Appointment, Board, PatientSummary, Ticket, words } from '../../features/appointments/appointment.models';
import { AppointmentService } from '../../features/appointments/appointment.service';
import { InvoiceSummary } from '../../features/billing/billing.models';
import { BillingService } from '../../features/billing/billing.service';
import { Conversation, Task, overdue, titleOf } from '../../features/collaboration/collaboration.models';
import { CollaborationService } from '../../features/collaboration/collaboration.service';
import { RecentConsultation } from '../../features/clinical/consultation.models';
import { ConsultationService } from '../../features/clinical/consultation.service';
import { ReviewRow, Stage as LabStage, WorklistRow as LabRow } from '../../features/laboratory/laboratory.models';
import { LaboratoryService } from '../../features/laboratory/laboratory.service';
import { Inpatient } from '../../features/nursing/nursing.models';
import { NursingService } from '../../features/nursing/nursing.service';
import { QueueEntry, StockLine } from '../../features/pharmacy/pharmacy.models';
import { PharmacyService } from '../../features/pharmacy/pharmacy.service';
import { Stage as ImagingStage, WorklistRow as ImagingRow } from '../../features/radiology/radiology.models';
import { RadiologyService } from '../../features/radiology/radiology.service';
import { AuthService } from '../auth/auth.service';
import { QuietLoads } from '../http/quiet.service';
import { IconName } from '../navigation';
import { FacilityDirectory } from '../organization/facility-directory.service';
import { Tariff } from '../organization/organization.models';
import { OrganizationService } from '../organization/organization.service';
import { PlanSummary, reviewDue } from '../../features/plans/plan.models';
import { PlanService } from '../../features/plans/plan.service';
import { addDays, localDate } from './dates';

export type Tone = 'brand' | 'teal' | 'warning' | 'danger';

/** Several pieces of waiting work of one kind, such as results to review. */
export interface Reminder {
  id: string;
  icon: IconName;
  tone: Tone;
  count: number;
  text: string;
  action: string;
  path: string;
}

/** One thing that happened and waits for this person. */
export interface Notification {
  id: string;
  icon: IconName;
  tone: Tone;
  text: string;
  at: string;
  path: string;
  params?: Record<string, string>;
}

export interface RiskAlert {
  id: string;
  level: 'High' | 'Medium';
  patientId: string;
  reason: string;
  path: string;
  params?: Record<string, string>;
}

/** A queue ticket with the clinic it waits in. */
export interface QueuedTicket extends Ticket {
  clinicId: string;
  clinicName: string;
}

/** What one service said, or that it has not, or could not. */
export class Source<T> {
  readonly value = signal<T | null>(null);
  readonly failed = signal(false);
  readonly loading = computed(() => this.on() && this.value() === null && !this.failed());

  constructor(
    /** Whether this person's permissions open it. What is not open is not asked for and not shown. */
    readonly on: Signal<boolean>,
    readonly load: () => Observable<T>,
    readonly patients: (value: T) => string[] = () => []
  ) {}
}

/**
 * The signed-in person's waiting work at the current facility, asked of each
 * service their permissions open. The dashboard, the notification bell and the
 * sidebar counters all read from here, so they cannot disagree.
 *
 * Nothing here is estimated: a count is the length of a list a service
 * returned, and a list that could not be loaded says so.
 */
@Injectable({ providedIn: 'root' })
export class WorkService {
  private readonly auth = inject(AuthService);
  private readonly directory = inject(FacilityDirectory);
  private readonly quiet = inject(QuietLoads);
  private readonly appointmentsApi = inject(AppointmentService);
  private readonly consultationsApi = inject(ConsultationService);
  private readonly labApi = inject(LaboratoryService);
  private readonly imagingApi = inject(RadiologyService);
  private readonly pharmacyApi = inject(PharmacyService);
  private readonly billingApi = inject(BillingService);
  private readonly wardsApi = inject(AdmissionService);
  private readonly nursingApi = inject(NursingService);
  private readonly accessApi = inject(CareAccessService);
  private readonly organizationApi = inject(OrganizationService);
  private readonly collaborationApi = inject(CollaborationService);
  private readonly plansApi = inject(PlanService);

  private readonly names = signal<Map<string, PatientSummary>>(new Map());
  /** Goes up when the person or the facility changes, so a late answer for the previous one is dropped. */
  private generation = 0;
  private loadedAt = 0;

  readonly zone = computed(() => {
    const id = this.auth.facilityId();
    return (id && this.directory.byId().get(id)?.timeZone) || undefined;
  });

  /** A doctor sees their own list; the desk sees the facility's. */
  readonly ownList = computed(() => !this.can('appointment.manage', 'queue.manage'));

  readonly appointments = new Source<Appointment[]>(
    computed(() => this.can('appointment.manage', 'queue.manage') || (this.can('queue.call') && this.can('encounter.sign'))),
    () => this.appointmentsOn(this.today()), (list) => list.map((a) => a.patientId));
  readonly yesterday = new Source<Appointment[]>(this.appointments.on, () => this.appointmentsOn(addDays(this.today(), -1)));
  readonly boards = new Source<Board[]>(
    computed(() => this.can('queue.manage', 'queue.call', 'triage.record')),
    () => this.appointmentsApi.clinics().pipe(switchMap((clinics) => clinics.length
      ? forkJoin(clinics.map((c) => this.quiet.run(this.appointmentsApi.board(c.id)))) : of([]))),
    (boards) => boards.flatMap((b) => b.tickets.map((t) => t.patientId)));
  readonly consultations = new Source<RecentConsultation[]>(
    computed(() => this.can('encounter.sign')), () => this.consultationsApi.mine(), (list) => list.map((c) => c.patientId));
  /** Active treatment plans this doctor leads. */
  readonly plans = new Source<PlanSummary[]>(
    computed(() => this.can('encounter.sign')), () => this.plansApi.mine(), (list) => list.map((p) => p.patientId));
  readonly plansDue = computed(() => (this.plans.value() ?? []).filter((p) => reviewDue(p, this.today())));
  readonly labReview = new Source<ReviewRow[]>(
    computed(() => this.can('order.place')), () => this.labApi.toReview(), (list) => list.map((r) => r.patientId));
  readonly lab = new Source<Array<{ stage: LabStage; rows: LabRow[] }>>(
    computed(() => this.labStages().length > 0),
    () => forkJoin(this.labStages().map((stage) => this.labApi.worklist(stage).pipe(map((rows) => ({ stage, rows }))))),
    (stages) => stages.flatMap((s) => s.rows.map((r) => r.patientId)));
  readonly imaging = new Source<Array<{ stage: ImagingStage; rows: ImagingRow[] }>>(
    computed(() => this.imagingStages().length > 0),
    () => forkJoin(this.imagingStages().map((stage) => this.imagingApi.worklist(stage).pipe(map((rows) => ({ stage, rows }))))),
    (stages) => stages.flatMap((s) => s.rows.map((r) => r.patientId)));
  readonly prescriptions = new Source<QueueEntry[]>(
    computed(() => this.can('pharmacy.dispense')), () => this.pharmacyApi.queue(true), (list) => list.map((p) => p.patientId));
  readonly stock = new Source<StockLine[]>(computed(() => this.can('stock.manage')), () => this.pharmacyApi.stock());
  readonly invoices = new Source<InvoiceSummary[]>(
    computed(() => this.can('billing.collect', 'billing.invoice')),
    () => forkJoin([this.billingApi.invoices('OPEN'), this.billingApi.invoices('UNPAID')]).pipe(map(([a, b]) => [...a, ...b])),
    (list) => list.map((i) => i.patientId));
  readonly wards = new Source<Ward[]>(
    computed(() => this.can('admission.manage', 'admission.request', 'ward.manage')), () => this.wardsApi.board());
  readonly bedRequests = new Source<AdmissionRequest[]>(
    computed(() => this.can('admission.manage')), () => this.wardsApi.requests(), (list) => list.map((r) => r.patientId));
  readonly inpatients = new Source<Inpatient[]>(
    computed(() => this.can('medication.administer', 'encounter.sign')), () => this.nursingApi.inpatients(),
    (list) => list.map((i) => i.patientId));
  readonly grants = new Source<BreakGlassGrant[]>(
    computed(() => this.can('access.review')), () => this.accessApi.grants(true), (list) => list.map((g) => g.patientId));
  readonly tariffs = new Source<Tariff[]>(
    computed(() => this.can('billing.approve')), () => this.organizationApi.tariffs({ status: 'DRAFT' }));

  /** Everyone on the staff has messages and tasks; the service refuses patient accounts. */
  readonly conversations = new Source<Conversation[]>(computed(() => true), () => this.collaborationApi.conversations());
  /** Open tasks: mine, and those waiting for someone in my role to take. */
  readonly tasks = new Source<{ mine: Task[]; team: Task[] }>(computed(() => true),
    () => forkJoin({ mine: this.collaborationApi.tasks('mine'), team: this.collaborationApi.tasks('team') }),
    (t) => (this.can('patient.read') ? [...t.mine, ...t.team].flatMap((x) => (x.patientId ? [x.patientId] : [])) : []));

  private readonly sources: Array<Source<any>> = [
    this.conversations, this.tasks,
    this.appointments, this.yesterday, this.boards, this.consultations, this.plans, this.labReview, this.lab, this.imaging,
    this.prescriptions, this.stock, this.invoices, this.wards, this.bedRequests, this.inpatients, this.grants, this.tariffs
  ];

  /** Everyone in the facility's clinics who has not been seen yet, longest wait first within each urgency. */
  readonly tickets = computed<QueuedTicket[]>(() => (this.boards.value() ?? []).flatMap((b) =>
    b.tickets.map((t) => ({ ...t, clinicId: b.departmentId, clinicName: b.departmentName }))));
  readonly waiting = computed(() => {
    const urgency = ['RED', 'ORANGE', 'YELLOW', 'GREEN', 'BLUE'];
    const rank = (t: QueuedTicket) => (t.triageLevel ? urgency.indexOf(t.triageLevel) : 3);
    return this.tickets().filter((t) => t.status === 'WAITING')
      .sort((a, b) => rank(a) - rank(b) || a.issuedAt.localeCompare(b.issuedAt));
  });

  readonly risks = computed<RiskAlert[]>(() => {
    const alerts: RiskAlert[] = [];
    for (const t of this.tickets()) {
      if (t.triageLevel !== 'RED' && t.triageLevel !== 'ORANGE') continue;
      alerts.push({
        id: `ticket-${t.id}`, level: t.triageLevel === 'RED' ? 'High' : 'Medium', patientId: t.patientId,
        reason: `Triage ${words(t.triageLevel).toLowerCase()} · ${t.clinicName}, ${words(t.status).toLowerCase()}`, path: '/queue'
      });
    }
    for (const r of this.labReview.value() ?? []) {
      if (!r.critical) continue;
      alerts.push({
        id: `lab-${r.id}`, level: 'High', patientId: r.patientId, reason: `Critical result · ${r.testName}`,
        path: `/consultation/${r.encounterId}`
      });
    }
    for (const i of this.inpatients.value() ?? []) {
      if (i.latestRisk !== 'HIGH' && i.latestRisk !== 'MEDIUM') continue;
      alerts.push({
        id: `news-${i.admissionId}`, level: i.latestRisk === 'HIGH' ? 'High' : 'Medium', patientId: i.patientId,
        reason: `Early warning score ${i.latestScore} · inpatient`, path: `/nursing/patients/${i.patientId}`
      });
    }
    return alerts.sort((a, b) => Number(b.level === 'High') - Number(a.level === 'High'));
  });

  readonly unreadMessages = computed(() => (this.conversations.value() ?? []).reduce((n, c) => n + c.unread, 0));

  readonly followUps = computed(() => (this.appointments.value() ?? []).filter((a) => a.type === 'FOLLOW_UP' && !gone(a)));

  readonly reminders = computed<Reminder[]>(() => {
    const out: Reminder[] = [];
    const add = (id: string, count: number, icon: IconName, tone: Tone, one: string, many: string, action: string, path: string) => {
      if (count > 0) out.push({ id, count, icon, tone, text: `${count} ${count === 1 ? one : many}`, action, path });
    };
    const lab = (stage: LabStage) => this.lab.value()?.find((s) => s.stage === stage)?.rows.length ?? 0;
    const scan = (stage: ImagingStage) => this.imaging.value()?.find((s) => s.stage === stage)?.rows.length ?? 0;
    const tasks = this.tasks.value();
    const late = [...(tasks?.mine ?? []), ...(tasks?.team ?? [])].filter((t) => overdue(t, Date.now())).length;
    add('late', late, 'alert', 'danger', 'task overdue', 'tasks overdue', 'Open', '/tasks');
    add('review', this.labReview.value()?.length ?? 0, 'flask', 'brand', 'lab result to review', 'lab results to review', 'Review', '/consultations');
    add('sign', (this.consultations.value() ?? []).filter((c) => c.status === 'IN_PROGRESS').length, 'file', 'warning',
      'consultation to sign', 'consultations to sign', 'Sign', '/consultations');
    add('plans', this.plansDue().length, 'target', 'teal', 'treatment plan to review', 'treatment plans to review', 'Review', '/treatment-plans');
    add('follow', this.followUps().filter((a) => a.status === 'BOOKED').length, 'calendar', 'teal',
      'follow-up still to arrive today', 'follow-ups still to arrive today', 'View', this.ownList() ? '/queue' : '/appointments');
    add('beds', this.bedRequests.value()?.length ?? 0, 'bed', 'warning', 'patient waiting for a bed', 'patients waiting for a bed', 'Admit', '/wards');
    add('collect', lab('collect'), 'flask', 'brand', 'specimen to collect', 'specimens to collect', 'Collect', '/laboratory');
    add('receive', lab('receive'), 'flask', 'brand', 'specimen to receive', 'specimens to receive', 'Receive', '/laboratory');
    add('enter', lab('enter'), 'flask', 'teal', 'test waiting for results', 'tests waiting for results', 'Enter', '/laboratory');
    add('verify', lab('verify'), 'check', 'warning', 'result to verify', 'results to verify', 'Verify', '/laboratory');
    add('schedule', scan('requested'), 'scan', 'brand', 'imaging request to schedule', 'imaging requests to schedule', 'Schedule', '/radiology');
    add('report', scan('to-report'), 'scan', 'warning', 'study to report', 'studies to report', 'Report', '/radiology');
    const rx = this.prescriptions.value() ?? [];
    add('rx-verify', rx.filter((p) => p.toVerify > 0).length, 'pill', 'warning', 'prescription to verify', 'prescriptions to verify', 'Verify', '/pharmacy');
    add('rx-dispense', rx.filter((p) => p.toDispense > 0).length, 'pill', 'brand', 'prescription to dispense', 'prescriptions to dispense', 'Dispense', '/pharmacy');
    const stock = (this.stock.value() ?? []).filter((s) => s.available > 0);
    add('expired', stock.filter((s) => s.expired).length, 'alert', 'danger', 'expired batch in stock', 'expired batches in stock', 'Remove', '/pharmacy/stock');
    add('expiring', stock.filter((s) => s.expiringSoon && !s.expired).length, 'box', 'warning', 'batch expiring soon', 'batches expiring soon', 'Check', '/pharmacy/stock');
    const invoices = this.invoices.value() ?? [];
    add('open', invoices.filter((i) => i.status === 'OPEN').length, 'file', 'brand', 'invoice to issue', 'invoices to issue', 'Issue', '/billing');
    add('unpaid', invoices.filter((i) => i.status !== 'OPEN').length, 'wallet', 'warning', 'invoice to collect', 'invoices to collect', 'Collect', '/billing');
    add('tariffs', this.tariffs.value()?.length ?? 0, 'tag', 'warning', 'price to approve', 'prices to approve', 'Approve', '/catalogue');
    add('grants', this.grants.value()?.length ?? 0, 'shield', 'danger', 'emergency access to review', 'emergency accesses to review', 'Review', '/access-reviews');
    return out;
  });

  readonly notifications = computed<Notification[]>(() => {
    const out: Notification[] = [];
    for (const r of this.labReview.value() ?? []) {
      out.push({
        id: `review-${r.id}`, icon: r.critical ? 'alert' : 'flask', tone: r.critical ? 'danger' : 'brand', at: r.releasedAt,
        text: `${r.testName} for ${this.nameOf(r.patientId)} is ready${r.critical ? ', with a critical value' : ''}.`,
        path: `/consultation/${r.encounterId}`
      });
    }
    for (const t of this.tickets()) {
      if (t.status !== 'WAITING' || (t.triageLevel !== 'RED' && t.triageLevel !== 'ORANGE')) continue;
      out.push({
        id: `urgent-${t.id}-${t.triageLevel}`, icon: 'alert', tone: 'danger', at: t.issuedAt, path: '/queue',
        text: `${this.nameOf(t.patientId)} is waiting in ${t.clinicName}, triage ${words(t.triageLevel).toLowerCase()}.`
      });
    }
    for (const r of this.bedRequests.value() ?? []) {
      out.push({
        id: `bed-${r.id}`, icon: 'bed', tone: r.urgency === 'EMERGENCY' ? 'danger' : 'warning', at: r.requestedAt, path: '/wards',
        text: `${this.nameOf(r.patientId)} needs a bed (${words(r.urgency).toLowerCase()}).`
      });
    }
    for (const s of this.lab.value() ?? []) {
      for (const r of s.rows) {
        if (r.priority !== 'STAT' && !r.criticalPending) continue;
        out.push({
          id: `lab-${s.stage}-${r.id}`, icon: 'flask', tone: r.criticalPending ? 'danger' : 'warning', at: r.orderedAt, path: '/laboratory',
          text: `${r.testName} for ${this.nameOf(r.patientId)}: ${r.criticalPending ? 'critical value to call' : 'STAT, to ' + s.stage}.`
        });
      }
    }
    for (const s of this.imaging.value() ?? []) {
      for (const r of s.rows) {
        if (r.priority !== 'STAT') continue;
        out.push({
          id: `scan-${s.stage}-${r.id}`, icon: 'scan', tone: 'warning', at: r.orderedAt, path: '/radiology',
          text: `STAT ${r.procedureName} for ${this.nameOf(r.patientId)}.`
        });
      }
    }
    for (const p of this.prescriptions.value() ?? []) {
      out.push({
        id: `rx-${p.id}`, icon: 'pill', tone: p.priority === 'STAT' ? 'danger' : 'brand', at: p.prescribedAt, path: '/pharmacy',
        text: `Prescription for ${this.nameOf(p.patientId)}${p.priority === 'ROUTINE' ? '' : ' (' + p.priority + ')'}.`
      });
    }
    for (const g of this.grants.value() ?? []) {
      out.push({
        id: `grant-${g.id}`, icon: 'shield', tone: 'danger', at: g.openedAt, path: '/access-reviews',
        text: `${g.userName ?? 'Someone'} used emergency access to a record.`
      });
    }
    const me = this.auth.currentUser()?.userId;
    for (const c of this.conversations.value() ?? []) {
      if (!c.unread) continue;
      // Who wrote, never what: the bell is open on shared screens.
      const from = c.direct ? `from ${titleOf(c, me)}` : `in "${c.subject}"`;
      out.push({
        id: `message-${c.id}-${c.lastMessage.seq}`, icon: 'message', tone: 'brand', at: c.lastMessageAt, path: '/messages', params: { c: c.id },
        text: `${c.unread === 1 ? 'New message' : c.unread + ' new messages'} ${from}.`
      });
    }
    for (const t of this.tasks.value()?.mine ?? []) {
      if (t.createdBy === me && !overdue(t, Date.now())) continue;
      const late = overdue(t, Date.now());
      out.push({
        id: `task-${t.id}-${late}`, icon: 'tasks', tone: late ? 'danger' : t.priority === 'URGENT' ? 'warning' : 'teal', at: late ? t.dueAt! : t.createdAt,
        path: '/tasks', text: late ? `Your task "${t.title}" is overdue.` : `${t.createdByName} gave you a task: ${t.title}.`
      });
    }
    for (const t of this.tasks.value()?.team ?? []) {
      const late = overdue(t, Date.now());
      out.push({
        id: `task-${t.id}-${late}`, icon: 'tasks', tone: late ? 'danger' : t.priority === 'URGENT' ? 'warning' : 'teal', at: late ? t.dueAt! : t.createdAt,
        path: '/tasks', params: { view: 'team' }, text: `Waiting for your role${late ? ', overdue' : ''}: ${t.title}.`
      });
    }
    return out.sort((a, b) => Number(b.tone === 'danger') - Number(a.tone === 'danger') || b.at.localeCompare(a.at));
  });

  private readonly seen = signal<Set<string>>(new Set());
  readonly unread = computed(() => this.notifications().filter((n) => !this.seen().has(n.id)).length);

  constructor() {
    // The branch's time zone decides which day is today, so loading waits for the directory.
    const key = computed(() => {
      const user = this.auth.currentUser();
      return user && !user.mfaEnrolmentOnly && user.facilityId && this.directory.settled()
        ? `${user.userId}|${user.facilityId}` : null;
    });
    effect(() => {
      const signedIn = key();
      untracked(() => {
        this.clear();
        if (signedIn) this.refresh();
      });
    });
    // Messages should arrive without a click, wherever the person is working.
    const timer = setInterval(() => {
      if (key() && !document.hidden) this.loadAll([this.conversations, this.tasks]);
    }, 20_000);
    inject(DestroyRef).onDestroy(() => clearInterval(timer));
  }

  /** A load whose screen shows its own failure. */
  quietly<T>(load: Observable<T>): Observable<T> {
    return this.quiet.run(load);
  }

  today(): string {
    return localDate(new Date(), this.zone());
  }

  appointmentsOn(date: string): Observable<Appointment[]> {
    return this.ownList() ? this.appointmentsApi.mine(date) : this.appointmentsApi.appointments(date);
  }

  refresh(): void {
    const user = this.auth.currentUser();
    if (!user?.facilityId || user.mfaEnrolmentOnly) return;
    this.loadedAt = Date.now();
    this.loadAll(this.sources);
  }

  refreshMessages(): void {
    this.loadAll([this.conversations]);
  }

  refreshPlans(): void {
    this.loadAll([this.plans]);
  }

  refreshTasks(): void {
    this.loadAll([this.tasks]);
  }

  private loadAll(sources: Array<Source<any>>): void {
    const user = this.auth.currentUser();
    if (!user?.facilityId || user.mfaEnrolmentOnly) return;
    const generation = this.generation;
    for (const source of sources) {
      if (!source.on()) continue;
      this.quiet.run(source.load()).subscribe({
        next: (value) => {
          if (generation !== this.generation) return;
          source.value.set(value);
          source.failed.set(false);
          this.lookUp(source.patients(value));
        },
        error: () => {
          if (generation !== this.generation) return;
          // An old count would read as today's, so it goes.
          source.value.set(null);
          source.failed.set(true);
        }
      });
    }
  }

  /** For screens that only need a recent picture. */
  refreshIfOlderThan(seconds: number): void {
    if (Date.now() - this.loadedAt > seconds * 1000) this.refresh();
  }

  markSeen(): void {
    this.seen.set(new Set(this.notifications().map((n) => n.id)));
  }

  patient(id: string): PatientSummary | undefined {
    return this.names().get(id);
  }

  nameOf(id: string): string {
    const p = this.names().get(id);
    return p ? (p.restricted ? 'Restricted record' : p.fullName ?? 'Unnamed patient') : 'Patient';
  }

  /** Adds names to the shared list, for ids not yet known. */
  lookUp(ids: string[]): void {
    const missing = [...new Set(ids)].filter((id) => !this.names().has(id));
    const generation = this.generation;
    for (let i = 0; i < missing.length; i += 200) {
      this.quiet.run(this.appointmentsApi.patients(missing.slice(i, i + 200))).pipe(catchError(() => of(new Map<string, PatientSummary>())))
        .subscribe((found) => {
          if (generation === this.generation) this.names.update((known) => new Map([...known, ...found]));
        });
    }
  }

  /** Waiting work per module, for the sidebar. */
  counter(path: string): number {
    switch (path) {
      case '/messages': return this.unreadMessages();
      case '/tasks': return (this.tasks.value()?.mine.length ?? 0) + (this.tasks.value()?.team.length ?? 0);
      case '/queue': return this.waiting().length;
      case '/consultations': return (this.labReview.value()?.length ?? 0)
        + (this.consultations.value() ?? []).filter((c) => c.status === 'IN_PROGRESS').length;
      case '/laboratory': return (this.lab.value() ?? []).reduce((n, s) => n + s.rows.length, 0);
      case '/radiology': return (this.imaging.value() ?? []).reduce((n, s) => n + s.rows.length, 0);
      case '/pharmacy': return this.prescriptions.value()?.length ?? 0;
      case '/wards': return this.bedRequests.value()?.length ?? 0;
      case '/billing': return this.invoices.value()?.length ?? 0;
      case '/catalogue': return this.tariffs.value()?.length ?? 0;
      case '/treatment-plans': return this.plansDue().length;
      case '/access-reviews': return this.grants.value()?.length ?? 0;
      default: return 0;
    }
  }

  private clear(): void {
    this.generation++;
    this.names.set(new Map());
    this.seen.set(new Set());
    for (const source of this.sources) {
      source.value.set(null);
      source.failed.set(false);
    }
  }

  private can(...permissions: string[]): boolean {
    return permissions.some((p) => this.auth.hasPermission(p));
  }

  /** The stages the laboratory lets this person read. */
  private labStages(): LabStage[] {
    return [
      ...(this.can('lab.collect') ? ['collect' as const] : []),
      ...(this.can('lab.process') ? ['receive' as const, 'enter' as const] : []),
      ...(this.can('lab.verify') ? ['verify' as const] : [])
    ];
  }

  private imagingStages(): ImagingStage[] {
    return [
      ...(this.can('imaging.perform') ? ['requested' as const, 'scheduled' as const, 'in-progress' as const] : []),
      ...(this.can('imaging.report') ? ['to-report' as const] : [])
    ];
  }
}

/** Cancelled, or did not come. */
export function gone(a: Appointment): boolean {
  return a.status === 'CANCELLED' || a.status === 'DID_NOT_ATTEND';
}
