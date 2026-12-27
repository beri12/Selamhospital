import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { Observable } from 'rxjs';
import { AuthService } from '../../core/auth/auth.service';
import { roleName } from '../../core/navigation';
import { WorkService } from '../../core/work/work.service';
import { dayAndTime } from '../appointments/appointment.models';
import { refusal } from '../appointments/appointment.service';
import { Colleague, Task, TaskEvent, TaskView, overdue } from './collaboration.models';
import { CollaborationService } from './collaboration.service';
import { PatientPickerComponent } from './patient-picker.component';

const VIEWS: Array<{ view: TaskView; label: string; empty: string }> = [
  { view: 'mine', label: 'Mine', empty: 'You have no open tasks.' },
  { view: 'team', label: 'For my role', empty: 'Nothing is waiting for someone in your role.' },
  { view: 'sent', label: 'Given by me', empty: 'None of the tasks you gave is still open.' },
  { view: 'finished', label: 'Finished', empty: 'No task of yours was finished in the last 30 days.' }
];
type Step = 'done' | 'hand' | 'cancel';

/** Tasks staff give each other at this branch: to one person, or to a role, where whoever takes it has it. */
@Component({
  changeDetection: ChangeDetectionStrategy.Eager,
  selector: 'selam-tasks',
  imports: [FormsModule, RouterLink, PatientPickerComponent],
  template: `
    <div class="flex flex-col gap-4 max-w-5xl">
      <div class="flex items-center gap-3">
        <h1 class="text-2xl font-bold mr-auto">Tasks</h1>
        @if (!creating()) { <a routerLink="/tasks" [queryParams]="{ new: 1 }" class="min-h-[40px] px-4 rounded-control bg-brand text-white text-sm font-bold no-underline inline-flex items-center">New task</a> }
      </div>

      @if (creating()) {
        <form (ngSubmit)="create()" aria-label="New task" class="bg-white border border-line rounded-card p-4 grid gap-3 sm:grid-cols-2">
          <h2 class="text-[15px] font-bold sm:col-span-2">New task</h2>
          <label class="flex flex-col gap-1.5 sm:col-span-2"><span class="text-xs font-semibold text-slate">What needs doing</span>
            <input [(ngModel)]="title" name="title" maxlength="160" autocomplete="off" class="min-h-[40px] px-3 border border-line rounded-field text-sm" /></label>
          <label class="flex flex-col gap-1.5"><span class="text-xs font-semibold text-slate">For</span>
            <select [(ngModel)]="to" name="to" class="min-h-[40px] px-3 border border-line rounded-field text-sm bg-white">
              <option value="" disabled>Choose a person or a role</option>
              <optgroup label="Anyone in a role">@for (r of roles(); track r) { <option [value]="'r:' + r">Any {{ role(r).toLowerCase() }}</option> }</optgroup>
              <optgroup label="One person">@for (p of everyone(); track p.id) { <option [value]="'p:' + p.id">{{ p.fullName }}{{ p.id === me ? ' (you)' : ', ' + jobs(p) }}</option> }</optgroup>
            </select></label>
          <label class="flex flex-col gap-1.5"><span class="text-xs font-semibold text-slate">Due, if it has a time ({{ branch() }})</span>
            <input type="datetime-local" [(ngModel)]="due" name="due" class="min-h-[40px] px-3 border border-line rounded-field text-sm" /></label>
          <label class="flex flex-col gap-1.5 sm:col-span-2"><span class="text-xs font-semibold text-slate">Details</span>
            <textarea [(ngModel)]="details" name="details" rows="3" maxlength="2000" class="px-3 py-2 border border-line rounded-field text-sm"></textarea></label>
          <label class="flex items-center gap-2 text-sm font-semibold"><input type="checkbox" [(ngModel)]="urgent" name="urgent" class="w-4 h-4" /> Urgent</label>
          <div class="sm:col-span-2"><selam-patient-picker [(patientId)]="patientId" /></div>
          <p class="text-[12px] text-mute sm:col-span-2">Order tests, imaging and medicines on their own screens, where they are checked. A task does not replace an order.</p>
          @if (peopleFailed()) { <p role="alert" class="text-sm text-critical sm:col-span-2">Colleagues could not be loaded. <button type="button" class="underline font-semibold" (click)="loadPeople()">Try again</button></p> }
          @if (formError(); as e) { <p role="alert" class="text-sm text-critical sm:col-span-2">{{ e }}</p> }
          <div class="flex gap-2 sm:col-span-2">
            <button type="submit" [disabled]="busy() || !title.trim() || !to" class="min-h-[40px] px-5 rounded-control bg-brand text-white text-sm font-bold disabled:opacity-60">Give task</button>
            <a routerLink="/tasks" class="min-h-[40px] px-3 inline-flex items-center text-sm font-semibold text-slate no-underline">Cancel</a>
          </div>
        </form>
      }

      <div role="group" aria-label="Which tasks" class="flex flex-wrap gap-2">
        @for (v of views; track v.view) {
          <button type="button" (click)="show(v.view)" [attr.aria-pressed]="view() === v.view" class="min-h-[38px] px-4 rounded-control border text-[13px] font-semibold"
                  [class]="view() === v.view ? 'border-brand bg-brand-soft text-brand-deep' : 'border-line bg-white text-slate'">{{ v.label }}{{ count(v.view) ? ' (' + count(v.view) + ')' : '' }}</button>
        }
      </div>
      @if (error(); as e) { <p role="alert" class="text-sm text-critical bg-danger-soft border border-danger/30 rounded-field px-3 py-2">{{ e }}</p> }

      @if (list(); as tasks) {
        <ul class="flex flex-col gap-3">
          @for (t of tasks; track t.id) {
            <li class="bg-white border border-line rounded-card p-4 flex flex-col gap-2" [attr.data-testid]="'task'">
              <div class="flex flex-wrap items-center gap-2">
                <h2 class="text-[14.5px] font-bold mr-auto">{{ t.title }}</h2>
                @if (t.priority === 'URGENT') { <span class="px-2.5 py-1 rounded-control text-[11.5px] font-semibold bg-warning-soft text-caution">Urgent</span> }
                @if (late(t)) { <span class="px-2.5 py-1 rounded-control text-[11.5px] font-semibold bg-danger-soft text-critical">Overdue</span> }
                @if (t.status !== 'OPEN') { <span class="px-2.5 py-1 rounded-control text-[11.5px] font-semibold" [class]="t.status === 'DONE' ? 'bg-teal-soft text-teal-deep' : 'bg-canvas text-slate'">{{ t.status === 'DONE' ? 'Done' : 'Cancelled' }}</span> }
              </div>
              @if (t.details) { <p class="text-[13px] whitespace-pre-wrap break-words">{{ t.details }}</p> }
              <p class="text-[12px] text-slate">
                {{ t.assigneeName ?? (t.assigneeId ? 'Someone' : 'Any ' + role(t.assigneeRole!).toLowerCase()) }}{{ t.dueAt ? ' · due ' + when(t.dueAt) : '' }} · from {{ t.createdBy === me ? 'you' : t.createdByName }}, {{ when(t.createdAt) }}
              </p>
              @if (t.patientId; as p) {
                @if (readsPatients) { <a [routerLink]="['/patients', p]" class="self-start text-[12.5px] font-semibold text-brand-deep">About {{ work.nameOf(p) }}</a> }
                @else { <span class="text-[12px] text-mute">About a patient you cannot open</span> }
              }
              @if (t.closedAt) { <p class="text-[12px] text-slate">{{ t.closedByName }}, {{ when(t.closedAt) }}{{ t.closeNote ? ': ' + t.closeNote : '' }}</p> }

              @if (step()?.id === t.id) {
                <form (ngSubmit)="confirm(t)" class="border-t border-line pt-3 flex flex-col gap-2">
                  @if (step()!.kind === 'hand') {
                    <label class="flex flex-col gap-1.5"><span class="text-xs font-semibold text-slate">Give it to</span>
                      <select [(ngModel)]="handTo" name="handTo" class="min-h-[40px] px-3 border border-line rounded-field text-sm bg-white">
                        <option value="" disabled>Choose a person or a role</option>
                        <optgroup label="Anyone in a role">@for (r of roles(); track r) { <option [value]="'r:' + r">Any {{ role(r).toLowerCase() }}</option> }</optgroup>
                        <optgroup label="One person">@for (p of everyone(); track p.id) { @if (p.id !== t.assigneeId) { <option [value]="'p:' + p.id">{{ p.fullName }}{{ p.id === me ? ' (you)' : ', ' + jobs(p) }}</option> } }</optgroup>
                      </select></label>
                  }
                  <label class="flex flex-col gap-1.5"><span class="text-xs font-semibold text-slate">{{ noteNeeded(t) ? 'Reason' : 'Note (optional)' }}</span>
                    <input [(ngModel)]="note" name="note" maxlength="500" autocomplete="off" class="min-h-[40px] px-3 border border-line rounded-field text-sm" /></label>
                  <div class="flex gap-2">
                    <button type="submit" [disabled]="busy() || (noteNeeded(t) && !note.trim()) || (step()!.kind === 'hand' && !handTo)" class="min-h-[38px] px-4 rounded-control bg-brand text-white text-[13px] font-bold disabled:opacity-60">{{ { done: 'Mark as done', hand: 'Hand over', cancel: 'Cancel the task' }[step()!.kind] }}</button>
                    <button type="button" (click)="step.set(null)" class="min-h-[38px] px-3 text-[13px] font-semibold text-slate">Back</button>
                  </div>
                </form>
              } @else {
                <div class="flex flex-wrap gap-2">
                  @if (t.status === 'OPEN') {
                    @if (!t.assigneeId && holds(t)) { <button type="button" (click)="run(api.take(t.id))" [disabled]="busy()" class="min-h-[36px] px-4 rounded-control bg-brand text-white text-[13px] font-bold disabled:opacity-60">Take</button> }
                    @if (t.assigneeId === me) { <button type="button" (click)="begin(t, 'done')" class="min-h-[36px] px-4 rounded-control bg-brand text-white text-[13px] font-bold">Done</button> }
                    @if (t.assigneeId === me || t.createdBy === me) { <button type="button" (click)="begin(t, 'hand')" class="min-h-[36px] px-3 rounded-control border border-line bg-white text-[13px] font-semibold">Hand over</button> }
                    @if (t.createdBy === me) { <button type="button" (click)="begin(t, 'cancel')" class="min-h-[36px] px-3 rounded-control border border-line bg-white text-[13px] font-semibold text-critical">Cancel task</button> }
                  }
                  <button type="button" (click)="toggleHistory(t)" [attr.aria-expanded]="history()?.id === t.id" class="min-h-[36px] px-2 text-[12.5px] font-semibold text-brand-deep">History</button>
                </div>
              }
              @if (history()?.id === t.id) {
                <ol class="border-t border-line pt-2 flex flex-col gap-1 text-[12.5px]">
                  @for (h of history()!.events; track $index) { <li><span class="text-mute tabular-nums">{{ when(h.at) }}</span> {{ told(h) }}</li> }
                </ol>
              }
            </li>
          } @empty { <li class="bg-white border border-line rounded-card p-6 text-sm text-slate">{{ emptyText() }}</li> }
        </ul>
      } @else if (listFailed()) {
        <p role="alert" class="text-sm text-critical">Tasks could not be loaded. <button type="button" class="underline font-semibold" (click)="load()">Try again</button></p>
      } @else { <p class="text-sm text-mute">Loading…</p> }
    </div>
  `
})
export class TasksComponent {
  readonly api = inject(CollaborationService);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  readonly work = inject(WorkService);

  readonly views = VIEWS;
  readonly role = roleName;
  readonly me = this.auth.currentUser()?.userId;
  readonly readsPatients = this.auth.hasPermission('patient.read');

  readonly view = signal<TaskView>('mine');
  private readonly loaded = signal<Task[] | null>(null);
  private readonly loadFailed = signal(false);
  readonly creating = signal(false);
  readonly busy = signal(false);
  readonly error = signal<string | null>(null);
  readonly formError = signal<string | null>(null);
  readonly people = signal<Colleague[]>([]);
  readonly peopleFailed = signal(false);
  readonly step = signal<{ id: string; kind: Step } | null>(null);
  readonly history = signal<{ id: string; events: TaskEvent[] } | null>(null);
  readonly patientId = signal<string | null>(null);
  title = '';
  details = '';
  to = '';
  due = '';
  urgent = false;
  handTo = '';
  note = '';

  /** My own tasks and my role's are the ones the sidebar counts, so they come from the same place and stay current. */
  readonly list = computed(() => {
    const v = this.view();
    return v === 'mine' || v === 'team' ? this.work.tasks.value()?.[v] ?? null : this.loaded();
  });
  readonly listFailed = computed(() => (this.view() === 'mine' || this.view() === 'team' ? this.work.tasks.failed() : this.loadFailed()));
  readonly emptyText = computed(() => VIEWS.find((v) => v.view === this.view())!.empty);
  readonly branch = computed(() => (this.work.zone() ? 'branch time' : 'local time'));
  readonly everyone = computed<Colleague[]>(() => {
    const user = this.auth.currentUser();
    return user ? [{ id: user.userId, fullName: user.fullName, roles: user.roles }, ...this.people()] : this.people();
  });
  readonly roles = computed(() => [...new Set(this.everyone().flatMap((p) => p.roles))].sort());

  constructor() {
    this.loadPeople();
    inject(ActivatedRoute).queryParamMap.pipe(takeUntilDestroyed()).subscribe((q) => {
      const wanted = VIEWS.find((v) => v.view === q.get('view'))?.view ?? 'mine';
      this.creating.set(q.has('new'));
      this.formError.set(null);
      if (this.creating()) {
        this.patientId.set(q.get('patientId'));
        if (this.patientId()) this.work.lookUp([this.patientId()!]);
      }
      this.view.set(wanted);
      this.step.set(null);
      this.history.set(null);
      this.load();
    });
  }

  show(view: TaskView): void {
    this.router.navigate(['/tasks'], { queryParams: { view } });
  }

  load(): void {
    const view = this.view();
    this.work.refreshTasks();
    if (view === 'mine' || view === 'team') return;
    this.loadFailed.set(false);
    this.loaded.set(null);
    this.work.quietly(this.api.tasks(view)).subscribe({
      next: (list) => {
        if (view !== this.view()) return;
        this.loaded.set(list);
        if (this.readsPatients) this.work.lookUp(list.flatMap((t) => (t.patientId ? [t.patientId] : [])));
      },
      error: () => { if (view === this.view()) this.loadFailed.set(true); }
    });
  }

  loadPeople(): void {
    this.peopleFailed.set(false);
    this.work.quietly(this.api.colleagues()).subscribe({ next: (p) => this.people.set(p), error: () => this.peopleFailed.set(true) });
  }

  create(): void {
    if (this.busy() || !this.title.trim() || !this.to) return;
    this.busy.set(true);
    this.formError.set(null);
    this.api.create({
      title: this.title.trim(), details: this.details.trim() || undefined, priority: this.urgent ? 'URGENT' : 'ROUTINE',
      dueAt: this.due || undefined, patientId: this.patientId() ?? undefined, ...assignee(this.to)
    }).subscribe({
      next: (t) => {
        this.busy.set(false);
        this.title = this.details = this.to = this.due = '';
        this.urgent = false;
        this.patientId.set(null);
        this.router.navigate(['/tasks'], { queryParams: { view: t.assigneeId === this.me ? 'mine' : 'sent' } });
      },
      error: (e) => { this.busy.set(false); this.formError.set(refusal(e)); }
    });
  }

  begin(t: Task, kind: Step): void {
    this.step.set({ id: t.id, kind });
    this.note = '';
    this.handTo = '';
  }

  /** The author may hand over without saying why; the person who has the task may not. */
  noteNeeded(t: Task): boolean {
    const kind = this.step()?.kind;
    return kind === 'cancel' || (kind === 'hand' && t.createdBy !== this.me);
  }

  confirm(t: Task): void {
    const note = this.note.trim() || undefined;
    const kind = this.step()?.kind;
    if (kind === 'done') this.run(this.api.complete(t.id, note));
    else if (kind === 'hand') this.run(this.api.handOver(t.id, assignee(this.handTo), note));
    else if (kind === 'cancel') this.run(this.api.cancel(t.id, note!));
  }

  run(action: Observable<Task>): void {
    this.busy.set(true);
    this.error.set(null);
    action.subscribe({
      next: () => { this.busy.set(false); this.step.set(null); this.history.set(null); this.load(); },
      // Usually someone else was quicker, so the list is read again as well.
      error: (e) => { this.busy.set(false); this.error.set(refusal(e)); this.load(); }
    });
  }

  toggleHistory(t: Task): void {
    if (this.history()?.id === t.id) {
      this.history.set(null);
      return;
    }
    this.api.task(t.id).subscribe({
      next: (d) => this.history.set({ id: t.id, events: d.history }), error: (e) => this.error.set(refusal(e))
    });
  }

  told(h: TaskEvent): string {
    const to = h.givenTo ? (/^[A-Z_]+$/.test(h.givenTo) ? `any ${roleName(h.givenTo).toLowerCase()}` : h.givenTo) : '';
    const what = { CREATED: `gave this to ${to}`, TAKEN: 'took it', REASSIGNED: `handed it to ${to}`, DONE: 'finished it', CANCELLED: 'cancelled it' }[h.action];
    return `${h.byName} ${what}${h.note ? ': ' + h.note : ''}`;
  }

  count(view: TaskView): number {
    return view === 'mine' || view === 'team' ? this.work.tasks.value()?.[view].length ?? 0 : 0;
  }

  holds(t: Task): boolean {
    return !!t.assigneeRole && this.auth.hasRole(t.assigneeRole);
  }

  late(t: Task): boolean {
    return overdue(t, Date.now());
  }

  when(at: string): string {
    return dayAndTime(at, this.work.zone());
  }

  jobs(p: Colleague): string {
    return p.roles.map(roleName).join(', ');
  }
}

/** The person or role a choice in the list stands for. */
function assignee(choice: string): { assigneeId?: string; assigneeRole?: string } {
  return choice.startsWith('p:') ? { assigneeId: choice.slice(2) } : { assigneeRole: choice.slice(2) };
}
