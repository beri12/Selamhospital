import { ChangeDetectionStrategy, Component, DestroyRef, ElementRef, computed, inject, signal, viewChild } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { AuthService } from '../../core/auth/auth.service';
import { initials, roleName } from '../../core/navigation';
import { localDate } from '../../core/work/dates';
import { WorkService } from '../../core/work/work.service';
import { IconComponent } from '../../shared/components/icon.component';
import { clockTime, dayAndTime } from '../appointments/appointment.models';
import { refusal } from '../appointments/appointment.service';
import { Colleague, Conversation, Message, titleOf } from './collaboration.models';
import { CollaborationService } from './collaboration.service';
import { PatientPickerComponent } from './patient-picker.component';

/** How often an open conversation asks for new messages while its tab is in view. */
const POLL = 5_000;
const PAGE = 50;

/** Conversations between staff. The open one is in the address, so a notice can link to it and Back works. */
@Component({
  changeDetection: ChangeDetectionStrategy.Eager,
  selector: 'selam-messages',
  imports: [FormsModule, RouterLink, IconComponent, PatientPickerComponent],
  template: `
    <div class="flex flex-col gap-4 max-w-6xl">
      <div class="flex items-center gap-3">
        <h1 class="text-2xl font-bold mr-auto">Messages</h1>
        <a routerLink="/messages" [queryParams]="{ new: 1 }" class="min-h-[40px] px-4 rounded-control bg-brand text-white text-sm font-bold no-underline inline-flex items-center">New message</a>
      </div>

      <div class="grid gap-4 md:grid-cols-[300px_minmax(0,1fr)] items-start">
        <section aria-label="Conversations" class="bg-white border border-line rounded-card overflow-hidden" [class.hidden]="openId() || composing()" [class.md:block]="true">
          @if (work.conversations.failed()) {
            <p role="alert" class="p-4 text-sm text-critical">Conversations could not be loaded. <button type="button" class="underline font-semibold" (click)="work.refreshMessages()">Try again</button></p>
          } @else if (work.conversations.loading()) {
            <p class="p-4 text-sm text-mute">Loading…</p>
          } @else {
            <ul class="max-h-[calc(100vh-230px)] overflow-y-auto">
              @for (c of work.conversations.value() ?? []; track c.id) {
                <li class="border-b border-line last:border-0">
                  <a routerLink="/messages" [queryParams]="{ c: c.id }" [attr.aria-current]="c.id === openId() ? 'true' : null"
                     class="flex items-start gap-3 px-4 py-3 no-underline text-ink hover:bg-canvas" [class.bg-brand-soft]="c.id === openId()">
                    <span class="w-9 h-9 rounded-full bg-teal-soft text-teal-deep text-[11.5px] font-bold flex items-center justify-center shrink-0" aria-hidden="true">
                      @if (c.direct) { {{ letters(title(c)) }} } @else { <selam-icon name="users" [size]="16" /> }
                    </span>
                    <span class="flex-1 min-w-0 flex flex-col gap-0.5">
                      <span class="flex items-baseline gap-2"><span class="text-[13px] font-semibold truncate mr-auto">{{ title(c) }}</span>
                        <span class="text-[11px] text-mute whitespace-nowrap">{{ stamp(c.lastMessageAt) }}</span></span>
                      <span class="flex items-center gap-2"><span class="text-[12px] truncate mr-auto" [class]="c.unread ? 'font-semibold text-ink' : 'text-slate'">{{ c.lastMessage.senderId === me ? 'You: ' : '' }}{{ c.lastMessage.body }}</span>
                        @if (c.unread) { <span class="min-w-[18px] h-[18px] px-1 rounded-full bg-brand text-white text-[10.5px] font-bold tabular-nums flex items-center justify-center">{{ c.unread }}<span class="sr-only"> unread</span></span> }</span>
                    </span>
                  </a>
                </li>
              } @empty { <li class="p-4 text-sm text-slate">No conversations yet. Write to a colleague to start one.</li> }
            </ul>
          }
        </section>

        @if (composing()) {
          <form (ngSubmit)="start()" aria-label="New message" class="bg-white border border-line rounded-card p-4 flex flex-col gap-3">
            <h2 class="text-[15px] font-bold">New message</h2>
            @if (chosen().length) {
              <ul class="flex flex-wrap gap-2" aria-label="To">
                @for (p of chosen(); track p.id) {
                  <li class="inline-flex items-center gap-1 pl-3 pr-1 min-h-[32px] rounded-full bg-brand-soft text-brand-deep text-[12.5px] font-semibold">{{ p.fullName }}
                    <button type="button" (click)="toggle(p)" [attr.aria-label]="'Remove ' + p.fullName" class="w-6 h-6 rounded-full inline-flex items-center justify-center hover:bg-white"><selam-icon name="close" [size]="12" /></button></li>
                }
              </ul>
            }
            <label class="flex flex-col gap-1.5"><span class="text-xs font-semibold text-slate">Find a colleague by name or job</span>
              <input [ngModel]="filter()" (ngModelChange)="filter.set($event)" name="filter" autocomplete="off" class="min-h-[40px] px-3 border border-line rounded-field text-sm" /></label>
            @if (peopleFailed()) { <p role="alert" class="text-sm text-critical">Colleagues could not be loaded. <button type="button" class="underline font-semibold" (click)="loadPeople()">Try again</button></p> }
            <ul class="max-h-52 overflow-y-auto border border-line rounded-field">
              @for (p of matches(); track p.id) {
                <li><label class="flex items-center gap-3 px-3 py-2 text-[13px] hover:bg-canvas cursor-pointer">
                  <input type="checkbox" [checked]="isChosen(p)" (change)="toggle(p)" class="w-4 h-4" /><span class="font-semibold">{{ p.fullName }}</span><span class="text-mute">{{ jobs(p) }}</span></label></li>
              } @empty { <li class="px-3 py-2 text-[13px] text-slate">{{ people() ? 'No colleague at this branch matches.' : peopleFailed() ? '' : 'Loading…' }}</li> }
            </ul>
            @if (chosen().length > 1) {
              <label class="flex flex-col gap-1.5"><span class="text-xs font-semibold text-slate">Subject of the group</span>
                <input [(ngModel)]="subject" name="subject" maxlength="120" class="min-h-[40px] px-3 border border-line rounded-field text-sm" /></label>
              <p class="text-[12px] text-mute">The people in a group are fixed once it starts.</p>
            }
            <label class="flex flex-col gap-1.5"><span class="text-xs font-semibold text-slate">Message</span>
              <textarea [(ngModel)]="body" name="body" rows="4" maxlength="4000" class="px-3 py-2 border border-line rounded-field text-sm"></textarea></label>
            <selam-patient-picker [(patientId)]="patientId" />
            @if (error(); as e) { <p role="alert" class="text-sm text-critical">{{ e }}</p> }
            <div class="flex gap-2">
              <button type="submit" [disabled]="busy() || !chosen().length || !body.trim() || (chosen().length > 1 && !subject.trim())" class="min-h-[40px] px-5 rounded-control bg-brand text-white text-sm font-bold disabled:opacity-60">Send</button>
              <a routerLink="/messages" class="min-h-[40px] px-3 inline-flex items-center text-sm font-semibold text-slate no-underline">Cancel</a>
            </div>
          </form>
        } @else if (openId()) {
          <section aria-label="Conversation" class="bg-white border border-line rounded-card flex flex-col h-[calc(100vh-230px)] min-h-[420px]">
            @if (current(); as c) {
              <header class="px-4 py-3 border-b border-line flex items-center gap-3">
                <a routerLink="/messages" aria-label="All conversations" class="md:hidden w-9 h-9 -ml-2 rounded-full inline-flex items-center justify-center text-slate"><selam-icon name="chevron-left" [size]="18" /></a>
                <div class="min-w-0"><h2 class="text-[15px] font-bold truncate">{{ title(c) }}</h2><p class="text-[12px] text-mute truncate">{{ about(c) }}</p></div>
              </header>
            }
            <div #scroll class="flex-1 overflow-y-auto px-4 py-3 flex flex-col gap-2" tabindex="0" aria-label="Messages in this conversation" role="log">
              @if (more()) { <button type="button" (click)="older()" [disabled]="loadingOlder()" class="self-center min-h-[32px] px-3 text-[12.5px] font-semibold text-brand-deep">Show earlier messages</button> }
              @for (m of messages(); track m.id; let i = $index) {
                @if (i === 0 || dayOf(m) !== dayOf(messages()[i - 1])) { <p class="self-center text-[11px] font-semibold text-mute py-1">{{ dayLabel(m) }}</p> }
                <div class="max-w-[80%] rounded-2xl px-3.5 py-2 flex flex-col gap-0.5" [class]="m.senderId === me ? 'self-end bg-brand-soft' : 'self-start bg-canvas border border-line'">
                  @if (m.senderId !== me && !current()?.direct) { <span class="text-[11.5px] font-bold text-teal-deep">{{ m.senderName }}</span> }
                  <span class="text-[13.5px] whitespace-pre-wrap break-words">{{ m.body }}</span>
                  @if (m.patientId; as p) {
                    @if (readsPatients) { <a [routerLink]="['/patients', p]" class="text-[12px] font-semibold text-brand-deep">About {{ work.nameOf(p) }}</a> }
                    @else { <span class="text-[12px] text-mute">About a patient you cannot open</span> }
                  }
                  <span class="text-[10.5px] text-slate self-end tabular-nums">{{ clock(m.sentAt) }}</span>
                </div>
              }
              @if (readBy(); as r) { <p class="self-end text-[11px] text-mute">{{ r }}</p> }
              @if (failed()) { <p role="alert" class="text-sm text-critical">{{ failed() }}</p> }
            </div>
            @if (current()) {
              <form (ngSubmit)="send()" class="border-t border-line p-3 flex flex-col gap-2">
                <div class="flex items-end gap-2">
                  <textarea [(ngModel)]="body" name="reply" aria-label="Write a message" placeholder="Write a message" rows="2" maxlength="4000" (keydown.enter)="onEnter($any($event))"
                            class="flex-1 min-w-0 px-3 py-2 border border-line rounded-field text-[13.5px] resize-none"></textarea>
                  <button type="submit" [disabled]="busy() || !body.trim()" class="min-h-[42px] px-5 rounded-control bg-brand text-white text-sm font-bold disabled:opacity-60">Send</button>
                </div>
                <selam-patient-picker [(patientId)]="patientId" />
                @if (error(); as e) { <p role="alert" class="text-sm text-critical">{{ e }}</p> }
              </form>
            }
          </section>
        } @else {
          <p class="hidden md:block bg-white border border-line rounded-card p-8 text-sm text-slate">Choose a conversation, or write a new message. Only the people in a conversation can read it.</p>
        }
      </div>
    </div>
  `
})
export class MessagesComponent {
  private readonly api = inject(CollaborationService);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  readonly work = inject(WorkService);
  private readonly scroll = viewChild<ElementRef<HTMLElement>>('scroll');

  readonly me = this.auth.currentUser()?.userId;
  readonly readsPatients = this.auth.hasPermission('patient.read');
  readonly letters = initials;

  readonly openId = signal<string | null>(null);
  readonly composing = signal(false);
  readonly current = signal<Conversation | null>(null);
  readonly messages = signal<Message[]>([]);
  readonly more = signal(false);
  readonly loadingOlder = signal(false);
  readonly failed = signal<string | null>(null);
  readonly error = signal<string | null>(null);
  readonly busy = signal(false);

  readonly people = signal<Colleague[] | null>(null);
  readonly peopleFailed = signal(false);
  readonly chosen = signal<Colleague[]>([]);
  readonly filter = signal('');
  readonly patientId = signal<string | null>(null);
  body = '';
  subject = '';

  readonly matches = computed(() => {
    const words = this.filter().toLowerCase().split(/\s+/).filter(Boolean);
    return (this.people() ?? []).filter((p) => {
      const text = `${p.fullName} ${this.jobs(p)}`.toLowerCase();
      return words.every((w) => text.includes(w));
    });
  });

  /** Who has read my last message, when it is the last one. */
  readonly readBy = computed(() => {
    const last = this.messages().at(-1);
    const c = this.current();
    if (!last || !c || last.senderId !== this.me) return null;
    const read = c.participants.filter((p) => p.id !== this.me && p.lastReadSeq >= last.seq);
    if (!read.length) return 'Sent, not read yet';
    return c.direct ? 'Read' : `Read by ${read.map((p) => p.fullName).join(', ')}`;
  });

  constructor() {
    inject(ActivatedRoute).queryParamMap.pipe(takeUntilDestroyed()).subscribe((q) => {
      const id = q.get('c');
      const fresh = q.has('new');
      if (id === this.openId() && fresh === this.composing()) return;
      this.openId.set(id);
      this.composing.set(fresh);
      this.current.set(null);
      this.messages.set([]);
      this.more.set(false);
      this.failed.set(null);
      this.error.set(null);
      this.chosen.set([]);
      this.body = '';
      this.subject = '';
      this.patientId.set(q.get('patientId'));
      if (this.patientId()) this.work.lookUp([this.patientId()!]);
      if (id) this.load(id);
      if (fresh) this.loadPeople();
    });
    const timer = setInterval(() => this.poll(), POLL);
    inject(DestroyRef).onDestroy(() => clearInterval(timer));
    this.work.refreshMessages();
  }

  loadPeople(): void {
    this.peopleFailed.set(false);
    this.work.quietly(this.api.colleagues()).subscribe({
      next: (list) => this.people.set(list), error: () => this.peopleFailed.set(true)
    });
  }

  toggle(p: Colleague): void {
    this.chosen.update((list) => (list.some((x) => x.id === p.id) ? list.filter((x) => x.id !== p.id) : [...list, p]));
  }

  isChosen(p: Colleague): boolean {
    return this.chosen().some((x) => x.id === p.id);
  }

  start(): void {
    if (this.busy() || !this.chosen().length || !this.body.trim()) return;
    this.busy.set(true);
    this.error.set(null);
    this.api.start({
      participantIds: this.chosen().map((p) => p.id), body: this.body.trim(), patientId: this.patientId() ?? undefined,
      subject: this.chosen().length > 1 ? this.subject.trim() : undefined
    }).subscribe({
      next: (c) => {
        this.busy.set(false);
        this.work.refreshMessages();
        this.router.navigate(['/messages'], { queryParams: { c: c.id } });
      },
      error: (e) => { this.busy.set(false); this.error.set(refusal(e)); }
    });
  }

  /** Enter sends; Shift and Enter starts a new line. */
  onEnter(e: KeyboardEvent): void {
    if (e.shiftKey || e.isComposing) return;
    e.preventDefault();
    this.send();
  }

  send(): void {
    const id = this.openId();
    if (!id || this.busy() || !this.body.trim()) return;
    this.busy.set(true);
    this.error.set(null);
    this.api.send(id, this.body.trim(), this.patientId() ?? undefined).subscribe({
      next: (m) => {
        this.busy.set(false);
        this.work.refreshMessages();
        if (id !== this.openId()) return;
        this.body = '';
        this.patientId.set(null);
        // Anything that arrived just before this message is fetched with it, so nothing is skipped.
        if (m.seq === (this.messages().at(-1)?.seq ?? 0) + 1) this.add([m]);
        else this.poll();
      },
      error: (e) => { this.busy.set(false); this.error.set(refusal(e)); }
    });
  }

  older(): void {
    const id = this.openId();
    const first = this.messages()[0];
    if (!id || !first) return;
    this.loadingOlder.set(true);
    this.api.messages(id, { before: first.seq }).subscribe({
      next: (list) => {
        this.loadingOlder.set(false);
        if (id !== this.openId()) return;
        this.more.set(list.length === PAGE);
        this.merge(list);
      },
      error: () => this.loadingOlder.set(false)
    });
  }

  title(c: Conversation): string {
    return titleOf(c, this.me);
  }

  about(c: Conversation): string {
    const others = c.participants.filter((p) => p.id !== this.me);
    return c.direct ? `${this.jobs(others[0])}${others[0]?.working ? '' : ' · no longer works here'}` : others.map((p) => p.fullName).join(', ');
  }

  jobs(p: { roles: string[] } | undefined): string {
    return (p?.roles ?? []).map(roleName).join(', ');
  }

  clock(at: string): string {
    return clockTime(at, this.work.zone());
  }

  /** The time for today, and the day for before. */
  stamp(at: string): string {
    return localDate(new Date(at), this.work.zone()) === this.work.today() ? this.clock(at) : dayAndTime(at, this.work.zone()).split(',').slice(0, 2).join(',');
  }

  dayOf(m: Message): string {
    return localDate(new Date(m.sentAt), this.work.zone());
  }

  dayLabel(m: Message): string {
    return this.dayOf(m) === this.work.today() ? 'Today'
      : new Intl.DateTimeFormat('en-GB', { weekday: 'long', day: 'numeric', month: 'long', timeZone: this.work.zone() }).format(new Date(m.sentAt));
  }

  private load(id: string): void {
    this.work.quietly(this.api.conversation(id)).subscribe({
      next: (c) => { if (id === this.openId()) this.current.set(c); },
      error: (e) => { if (id === this.openId()) this.failed.set(refusal(e)); }
    });
    this.work.quietly(this.api.messages(id)).subscribe({
      next: (list) => {
        if (id !== this.openId()) return;
        this.more.set(list.length === PAGE);
        this.add(list);
      },
      error: (e) => { if (id === this.openId()) this.failed.set(refusal(e)); }
    });
  }

  private poll(): void {
    const id = this.openId();
    if (!id || document.hidden) return;
    const last = this.messages().at(-1)?.seq;
    this.work.quietly(this.api.messages(id, last === undefined ? {} : { after: last })).subscribe({
      next: (list) => {
        if (id !== this.openId()) return;
        this.failed.set(null);
        this.add(list);
      },
      error: () => { if (id === this.openId()) this.failed.set('New messages cannot be loaded right now. Trying again.'); }
    });
    // Who has read what. Messages fetched while the tab was hidden are marked read here, once it is in view.
    this.work.quietly(this.api.conversation(id)).subscribe({
      next: (c) => {
        if (id !== this.openId()) return;
        this.current.set(c);
        if (c.unread && last !== undefined && last >= c.lastMessage.seq) this.markRead(id, last);
      },
      error: () => undefined
    });
  }

  private add(list: Message[]): void {
    if (!list.length) return;
    this.merge(list);
    const id = this.openId()!;
    if (!document.hidden && list.some((m) => m.senderId !== this.me)) {
      this.markRead(id, list.at(-1)!.seq);
    }
    setTimeout(() => {
      const el = this.scroll()?.nativeElement;
      if (el) el.scrollTop = el.scrollHeight;
    });
  }

  private markRead(id: string, upTo: number): void {
    this.work.quietly(this.api.read(id, upTo)).subscribe({ next: () => this.work.refreshMessages(), error: () => undefined });
  }

  private merge(list: Message[]): void {
    this.work.lookUp(this.readsPatients ? list.flatMap((m) => (m.patientId ? [m.patientId] : [])) : []);
    this.messages.update((known) => [...new Map([...known, ...list].map((m) => [m.seq, m])).values()].sort((a, b) => a.seq - b.seq));
  }
}
