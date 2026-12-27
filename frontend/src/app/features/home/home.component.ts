import { ChangeDetectionStrategy, Component, OnDestroy, computed, effect, inject, signal, untracked } from '@angular/core';
import { NgTemplateOutlet } from '@angular/common';
import { RouterLink } from '@angular/router';
import { Subscription } from 'rxjs';
import { AuthService } from '../../core/auth/auth.service';
import { landingFor } from '../../core/auth/landing';
import { IconName, NAV, NavItem, initials, opens, roleName } from '../../core/navigation';
import { FacilityDirectory } from '../../core/organization/facility-directory.service';
import { ago, duration, format, localDate } from '../../core/work/dates';
import { Tone, WorkService, gone } from '../../core/work/work.service';
import { DonutComponent, Slice } from '../../shared/components/donut.component';
import { IconComponent } from '../../shared/components/icon.component';
import { MonthCalendarComponent } from '../../shared/components/month-calendar.component';
import { TONES } from '../../shared/components/tones';
import { Appointment, clockTime, dayAndTime, words } from '../appointments/appointment.models';
import { HeroArtComponent } from './hero-art.component';

interface Tile { id: string; label: string; value: number | null; failed: boolean; icon: IconName; tone: Tone; note: string; path: string; }
interface WorkRow { id: string; time: string; title: string; detail: string; badge: string; tone: Tone; path: string; }
interface WorkList { title: string; rows: WorkRow[]; more: number; path: string; empty: string; loading: boolean; failed: boolean; }
interface Chart { title: string; path: string; slices: Slice[]; empty: string; loading: boolean; failed: boolean; }

/**
 * The dashboard. Every figure is counted from a list a service returned for
 * this person at this facility (core/work); a panel is shown only when their
 * permissions open the work behind it, and a list that failed says so instead
 * of showing nothing.
 */
@Component({
  changeDetection: ChangeDetectionStrategy.Eager,
  selector: 'selam-home',
  imports: [NgTemplateOutlet, RouterLink, IconComponent, HeroArtComponent, DonutComponent, MonthCalendarComponent],
  template: `
    @if (auth.currentUser(); as user) {
      <div class="grid gap-4 max-w-[1640px] mx-auto" [class]="work.appointments.on() ? 'min-[1400px]:grid-cols-[minmax(0,1fr)_284px]' : ''">
        <div class="flex flex-col gap-4 min-w-0">

          <section aria-label="Welcome" class="relative overflow-hidden rounded-card border border-line bg-gradient-to-r from-brand-soft via-[#E9F3FF] to-[#F3F9FF] flex items-stretch min-h-[218px]">
            <div class="flex-1 min-w-0 px-6 sm:px-8 py-6 flex flex-col justify-center z-10">
              <p class="text-[19px] text-navy">{{ greeting() }},</p>
              <h1 class="text-[28px] sm:text-[32px] leading-tight font-extrabold tracking-tight text-brand">{{ addressed() }}!</h1>
              <p class="mt-2 text-[13px] text-slate max-w-[330px]">{{ summary() }}</p>
              <div class="mt-5 flex flex-wrap gap-x-7 gap-y-3 text-[12px]">
                <span class="flex items-center gap-2.5">
                  <selam-icon name="clock" [size]="19" class="text-brand" />
                  <span class="flex flex-col leading-snug"><b class="text-[13px] text-ink tabular-nums">{{ time() }}</b><span class="text-slate">{{ date() }}</span></span>
                </span>
                <span class="flex items-center gap-2.5">
                  <selam-icon name="pin" [size]="19" class="text-brand" />
                  <span class="flex flex-col leading-snug"><b class="text-[13px] text-ink">{{ facility() }}</b><span class="text-slate">{{ roles(user.roles) }}</span></span>
                </span>
              </div>
            </div>
            <selam-hero-art class="hidden min-[1180px]:block w-[270px] shrink-0 self-end h-[214px] -mr-2" />
            @if (start(); as s) {
              <div class="hidden sm:flex w-[236px] shrink-0 m-4 rounded-card bg-white border border-line shadow-card p-4 flex-col">
                @if (next(); as t) {
                  <span class="flex items-center gap-2 text-[13px] font-bold"><selam-icon name="queue" [size]="17" class="text-brand" /> Next patient</span>
                  <div class="mt-3 mb-3 shrink-0 rounded-control bg-brand-soft p-3 flex flex-col gap-0.5">
                    <span class="text-[13.5px] font-bold text-navy truncate">{{ work.nameOf(t.patientId) }}</span>
                    <span class="text-[11.5px] text-slate">{{ t.number }} · {{ t.clinicName }}</span>
                    <span class="text-[11.5px] text-slate">Waiting {{ waited(t.issuedAt) }}{{ t.triageLevel ? ' · triage ' + words(t.triageLevel).toLowerCase() : ' · not triaged' }}</span>
                  </div>
                } @else {
                  <span class="flex items-center gap-2 text-[13px] font-bold"><selam-icon [name]="s.icon" [size]="17" class="text-brand" /> Start work</span>
                  <p class="mt-3 mb-3 rounded-control bg-brand-soft p-3 text-[12px] leading-snug text-slate">{{ s.description }}.</p>
                }
                <a [routerLink]="s.path" data-testid="start-work"
                   class="mt-auto shrink-0 min-h-[40px] rounded-control bg-brand text-white text-[13px] font-bold no-underline flex items-center justify-center gap-2 hover:brightness-95">
                  Open {{ s.label.toLowerCase() }} <selam-icon name="arrow-right" [size]="15" />
                </a>
              </div>
            }
          </section>

          @if (tiles().length) {
            <section aria-label="Today in numbers" class="grid gap-3 grid-cols-[repeat(auto-fit,minmax(158px,1fr))]">
              @for (t of tiles(); track t.id) {
                <a [routerLink]="t.path" [attr.data-testid]="'tile-' + t.id"
                   class="bg-white border border-line rounded-card p-3.5 flex items-start gap-3 no-underline text-ink transition-colors hover:border-brand/50">
                  <span class="w-10 h-10 rounded-full flex items-center justify-center shrink-0" [class]="tones[t.tone]"><selam-icon [name]="t.icon" [size]="19" /></span>
                  <span class="flex flex-col min-w-0">
                    <span class="text-[11.5px] leading-tight text-slate">{{ t.label }}</span>
                    @if (t.failed) { <span class="mt-1.5 text-[12px] font-semibold text-critical">Could not be loaded</span> }
                    @else if (t.value === null) { <span class="mt-2 h-6 w-10 rounded bg-canvas animate-pulse"><span class="sr-only">Loading</span></span> }
                    @else {
                      <span class="text-[23px] font-bold leading-snug">{{ t.value }}</span>
                      <span class="text-[11px] leading-tight text-mute">{{ t.note }}</span>
                    }
                  </span>
                </a>
              }
            </section>
          }

          <div class="grid gap-4 grid-cols-[repeat(auto-fit,minmax(272px,1fr))]">
            @if (list(); as l) {
              <section class="bg-white border border-line rounded-card p-4 flex flex-col">
                <ng-container *ngTemplateOutlet="head; context: { title: l.title, path: l.path }" />
                <ng-container *ngTemplateOutlet="state; context: { $implicit: l, empty: !l.rows.length }" />
                <ul class="flex flex-col">
                  @for (r of l.rows; track r.id) {
                    <li>
                      <a [routerLink]="r.path" class="-mx-1.5 px-1.5 py-2 rounded-control flex items-center gap-3 no-underline text-ink hover:bg-canvas">
                        <span class="w-[3px] self-stretch rounded-full" [class]="bars[r.tone]" aria-hidden="true"></span>
                        <span class="w-[46px] text-[12px] font-semibold tabular-nums shrink-0">{{ r.time }}</span>
                        <span class="flex-1 min-w-0 flex flex-col leading-snug">
                          <span class="text-[12.5px] font-semibold truncate">{{ r.title }}</span>
                          <span class="text-[11.5px] text-mute truncate">{{ r.detail }}</span>
                        </span>
                        <span class="text-[11px] font-semibold px-2 py-1 rounded-md whitespace-nowrap" [class]="tones[r.tone]">{{ r.badge }}</span>
                      </a>
                    </li>
                  }
                </ul>
                @if (l.rows.length) {
                  <a [routerLink]="l.path" class="mt-auto min-h-[38px] rounded-control border border-line text-[12.5px] font-semibold text-brand-deep no-underline flex items-center justify-center hover:bg-brand-soft">
                    {{ l.more > 0 ? 'View all, ' + l.more + ' more' : 'View all' }}
                  </a>
                }
              </section>
            }

            @if (links().length) {
              <section aria-label="Quick links" class="bg-white border border-line rounded-card p-4 flex flex-col">
                <h2 class="text-[14px] font-bold mb-3">Quick links</h2>
                <div class="grid grid-cols-3 gap-2">
                  @for (m of links(); track m.path) {
                    <a [routerLink]="m.path" class="border border-line rounded-control px-0.5 py-3 flex flex-col items-center justify-start gap-2 text-center no-underline text-ink transition-colors hover:border-brand/50 hover:bg-brand-soft">
                      <span class="w-9 h-9 rounded-lg bg-brand-soft text-brand flex items-center justify-center"><selam-icon [name]="m.icon" [size]="19" /></span>
                      <span class="text-[11px] font-semibold leading-tight">{{ m.label }}</span>
                    </a>
                  }
                </div>
              </section>
            }

            @if (chart(); as c) {
              <section class="bg-white border border-line rounded-card p-4 flex flex-col">
                <ng-container *ngTemplateOutlet="head; context: { title: c.title, path: c.path }" />
                <ng-container *ngTemplateOutlet="state; context: { $implicit: c, empty: total(c) === 0 }" />
                @if (total(c)) { <selam-donut class="block my-auto py-2" [slices]="c.slices" [name]="c.title" /> }
                @if (waits(); as w) {
                  <dl class="mt-auto pt-3 border-t border-line grid grid-cols-2 gap-3">
                    <div><dt class="text-[11.5px] text-mute">Average wait now</dt><dd class="text-[15px] font-bold tabular-nums">{{ w.average }}</dd></div>
                    <div><dt class="text-[11.5px] text-mute">Longest wait now</dt><dd class="text-[15px] font-bold tabular-nums">{{ w.longest }}</dd></div>
                  </dl>
                }
              </section>
            }
          </div>

          <div class="grid gap-4 grid-cols-[repeat(auto-fit,minmax(204px,1fr))]">
            @if (work.appointments.on()) {
              <section class="bg-white border border-line rounded-card p-4">
                <ng-container *ngTemplateOutlet="head; context: { title: 'Upcoming visits', path: dayPath() }" />
                <ng-container *ngTemplateOutlet="state; context: { $implicit: sourceState(work.appointments), empty: !upcoming().length, text: 'No more bookings today.' }" />
                <ul class="flex flex-col gap-1">
                  @for (a of upcoming(); track a.id) {
                    <li class="py-1.5 flex items-center gap-2.5">
                      <span class="w-10 text-[12px] font-semibold tabular-nums">{{ clock(a.start) }}</span>
                      <ng-container *ngTemplateOutlet="face; context: { $implicit: a.patientId }" />
                      <span class="min-w-0 flex flex-col leading-snug">
                        <ng-container *ngTemplateOutlet="person; context: { $implicit: a.patientId }" />
                        <span class="text-[11.5px] text-mute truncate">{{ words(a.type) }}{{ work.ownList() ? '' : ' · ' + a.doctorName }}</span>
                      </span>
                    </li>
                  }
                </ul>
              </section>
            }

            @if (work.consultations.on()) {
              <section class="bg-white border border-line rounded-card p-4">
                <ng-container *ngTemplateOutlet="head; context: { title: 'Recent patients', path: '/consultations' }" />
                <ng-container *ngTemplateOutlet="state; context: { $implicit: sourceState(work.consultations), empty: !recent().length, text: 'You have not opened a consultation here yet.' }" />
                <ul class="flex flex-col gap-1">
                  @for (c of recent(); track c.id) {
                    <li>
                      <a [routerLink]="['/consultation', c.id]" class="-mx-1.5 px-1.5 py-1.5 rounded-control flex items-center gap-2.5 no-underline text-ink hover:bg-canvas">
                        <ng-container *ngTemplateOutlet="face; context: { $implicit: c.patientId }" />
                        <span class="flex-1 min-w-0 flex flex-col leading-snug">
                          <span class="text-[12.5px] font-semibold truncate">{{ work.nameOf(c.patientId) }}</span>
                          <span class="text-[11.5px] text-mute tabular-nums">{{ day(c.startedAt) }}</span>
                        </span>
                        <span class="text-[11px] font-semibold px-2 py-1 rounded-md" [class]="c.status === 'SIGNED' ? tones.teal : tones.warning">{{ c.status === 'SIGNED' ? 'Signed' : 'To sign' }}</span>
                      </a>
                    </li>
                  }
                </ul>
              </section>
            }

            @if (seesRisk()) {
              <section class="bg-white border border-line rounded-card p-4">
                <ng-container *ngTemplateOutlet="head; context: { title: 'Patient risk alerts', path: '' }" />
                @if (!work.risks().length) {
                  @if (riskFailed()) { <p class="text-[12.5px] font-semibold text-critical">Some alerts could not be loaded. Check the queue and the wards.</p> }
                  @else { <p class="text-[12.5px] text-slate">No urgent triage, critical result or high warning score right now.</p> }
                }
                <ul class="flex flex-col gap-2">
                  @for (r of work.risks().slice(0, 3); track r.id) {
                    <li>
                      <a [routerLink]="r.path" class="rounded-control p-2.5 flex items-start gap-2.5 no-underline text-ink hover:brightness-[.98]" [class]="r.level === 'High' ? 'bg-danger-soft' : 'bg-warning-soft'">
                        <selam-icon name="alert" [size]="20" class="mt-0.5" [class]="r.level === 'High' ? 'text-critical' : 'text-caution'" />
                        <span class="min-w-0 flex flex-col leading-snug">
                          <span class="text-[11.5px] font-bold" [class]="r.level === 'High' ? 'text-critical' : 'text-caution'">{{ r.level }} risk</span>
                          <span class="text-[12.5px] font-semibold truncate">{{ work.nameOf(r.patientId) }}</span>
                          <span class="text-[11.5px] text-slate">{{ r.reason }}</span>
                        </span>
                      </a>
                    </li>
                  }
                </ul>
                @if (work.risks().length > 3) { <p class="mt-2 text-[11.5px] text-mute">And {{ work.risks().length - 3 }} more.</p> }
              </section>
            }

            <section class="bg-white border border-line rounded-card p-4">
              <h2 class="text-[14px] font-bold mb-2">Smart reminders</h2>
              <ul class="flex flex-col gap-0.5">
                @for (r of work.reminders().slice(0, 6); track r.id) {
                  <li>
                    <a [routerLink]="r.path" class="-mx-1.5 px-1.5 py-1.5 rounded-control flex items-center gap-2.5 no-underline text-ink hover:bg-canvas">
                      <span class="w-7 h-7 rounded-lg flex items-center justify-center shrink-0" [class]="tones[r.tone]"><selam-icon [name]="r.icon" [size]="15" /></span>
                      <span class="flex-1 min-w-0 text-[12px] leading-snug">{{ r.text }}</span>
                      <span class="text-[12px] font-semibold text-brand-deep">{{ r.action }}</span>
                    </a>
                  </li>
                } @empty {
                  <li class="text-[12.5px] text-slate">Nothing is waiting for you.</li>
                }
              </ul>
            </section>

            @if (!work.appointments.on()) { <ng-container *ngTemplateOutlet="latest" /> }
          </div>
        </div>

        @if (work.appointments.on()) {
        <div class="grid gap-4 content-start grid-cols-[repeat(auto-fit,minmax(272px,1fr))] min-[1400px]:grid-cols-1">
            <section aria-label="Calendar" class="bg-white border border-line rounded-card p-4">
              <selam-month-calendar [today]="today()" [selected]="chosenDay()" (selectedChange)="picked.set($event)" />
            </section>
            <section class="bg-white border border-line rounded-card p-4" aria-labelledby="schedule-heading">
              <h2 id="schedule-heading" class="text-[14px] font-bold mb-2">{{ chosenDay() === today() ? "Today's schedule" : 'Schedule, ' + shortDay(chosenDay()) }}</h2>
              @if (dayFailed()) { <p class="text-[12.5px] font-semibold text-critical">This day could not be loaded.</p> }
              @else if (daySchedule(); as rows) {
                <ul class="flex flex-col">
                  @for (a of rows.slice(0, 6); track a.id) {
                    <li class="py-2 flex items-center gap-2.5">
                      <span class="w-[3px] self-stretch rounded-full" [class]="bars[statusTone(a)]" aria-hidden="true"></span>
                      <span class="w-10 text-[12px] font-semibold tabular-nums">{{ clock(a.start) }}</span>
                      <span class="flex-1 min-w-0 flex flex-col leading-snug">
                        <ng-container *ngTemplateOutlet="person; context: { $implicit: a.patientId }" />
                        <span class="text-[11.5px] text-mute truncate">{{ words(a.type) }}</span>
                      </span>
                      <span class="text-[11px] font-semibold px-2 py-1 rounded-md whitespace-nowrap" [class]="tones[statusTone(a)]">{{ status(a) }}</span>
                    </li>
                  } @empty { <li class="text-[12.5px] text-slate">Nothing is booked.</li> }
                </ul>
                @if (rows.length > 6) { <p class="text-[11.5px] text-mute mt-1">And {{ rows.length - 6 }} more.</p> }
              } @else { <p class="text-[12.5px] text-mute">Loading…</p> }
            </section>
          <ng-container *ngTemplateOutlet="latest" />
        </div>
        }
      </div>

      <ng-template #latest>
        <section class="bg-white border border-line rounded-card p-4">
          <h2 class="text-[14px] font-bold mb-2">Latest for you</h2>
          <ul class="flex flex-col gap-0.5">
            @for (n of work.notifications().slice(0, 5); track n.id) {
              <li>
                <a [routerLink]="n.path" [queryParams]="n.params" class="-mx-1.5 px-1.5 py-2 rounded-control flex items-start gap-2.5 no-underline text-ink hover:bg-canvas">
                  <span class="w-8 h-8 rounded-lg flex items-center justify-center shrink-0" [class]="tones[n.tone]"><selam-icon [name]="n.icon" [size]="16" /></span>
                  <span class="flex flex-col min-w-0"><span class="text-[12px] leading-snug">{{ n.text }}</span><span class="text-[11px] text-mute">{{ since(n.at) }}</span></span>
                </a>
              </li>
            } @empty { <li class="text-[12.5px] text-slate">No new notices.</li> }
          </ul>
        </section>
      </ng-template>
      <ng-template #head let-title="title" let-path="path">
        <div class="flex items-center gap-2 mb-2">
          <h2 class="text-[14px] font-bold mr-auto">{{ title }}</h2>
          @if (path) { <a [routerLink]="path" [attr.aria-label]="'View all: ' + title" class="whitespace-nowrap text-[12px] font-semibold text-brand-deep no-underline hover:underline">View all</a> }
        </div>
      </ng-template>
      <ng-template #state let-s let-empty="empty" let-text="text">
        @if (s.failed) { <p class="text-[12.5px] font-semibold text-critical">This could not be loaded. <button type="button" class="underline" (click)="work.refresh()">Try again</button></p> }
        @else if (s.loading) { <p class="text-[12.5px] text-mute">Loading…</p> }
        @else if (empty) { <p class="text-[12.5px] text-slate">{{ text ?? s.empty }}</p> }
      </ng-template>
      <ng-template #face let-id>
        <span class="w-8 h-8 rounded-full bg-teal-soft text-teal-deep text-[11px] font-bold flex items-center justify-center shrink-0" aria-hidden="true">{{ letters(id) }}</span>
      </ng-template>
      <ng-template #person let-id>
        @if (readsPatients) { <a [routerLink]="['/patients', id]" class="text-[12.5px] font-semibold text-ink no-underline hover:underline truncate">{{ work.nameOf(id) }}</a> }
        @else { <span class="text-[12.5px] font-semibold truncate">{{ work.nameOf(id) }}</span> }
      </ng-template>
    }
  `
})
export class HomeComponent implements OnDestroy {
  readonly auth = inject(AuthService);
  readonly work = inject(WorkService);
  private readonly directory = inject(FacilityDirectory);

  readonly tones = TONES;
  readonly bars: Record<Tone, string> = { brand: 'bg-brand', teal: 'bg-teal', warning: 'bg-warning', danger: 'bg-danger' };
  readonly words = words;
  readonly readsPatients = this.auth.hasPermission('patient.read');

  private readonly now = signal(new Date());
  private readonly clockTimer = setInterval(() => this.now.set(new Date()), 15_000);
  /** Only while this screen is open and looked at; every load is an audited read. */
  private readonly loadTimer = setInterval(() => {
    if (document.visibilityState === 'visible') this.work.refresh();
  }, 120_000);

  // ----- Welcome -----

  /** By the branch's clock, not the screen's. */
  readonly greeting = computed(() => {
    const hour = Number(new Intl.DateTimeFormat('en-GB', { hour: 'numeric', hourCycle: 'h23', timeZone: this.work.zone() }).format(this.now()));
    return hour < 12 ? 'Good morning' : hour < 17 ? 'Good afternoon' : 'Good evening';
  });
  /** Ethiopian names are given name then father's name, so the title goes with the given name and all of it is shown. */
  readonly addressed = computed(() => {
    const user = this.auth.currentUser();
    if (!user) return '';
    const doctor = user.roles.some((r) => ['DOCTOR', 'RADIOLOGIST', 'PATHOLOGIST', 'MEDICAL_DIRECTOR'].includes(r));
    return doctor && !/^dr\.?\s/i.test(user.fullName) ? `Dr. ${user.fullName}` : user.fullName;
  });
  readonly time = computed(() => clockTime(this.now().toISOString(), this.work.zone()));
  readonly date = computed(() => new Intl.DateTimeFormat('en-GB',
    { weekday: 'long', day: 'numeric', month: 'long', year: 'numeric', timeZone: this.work.zone() }).format(this.now()));
  readonly facility = computed(() => {
    const id = this.auth.facilityId();
    return id ? this.directory.nameOf(id) ?? 'Your facility' : 'No facility assigned';
  });
  readonly summary = computed(() => (this.work.reminders().length
    ? "Here is what's happening at your facility today, and what is waiting for you."
    : "Here is what's happening at your facility today."));

  private readonly modules = computed(() => NAV.filter((m) => !m.everyone && opens(m, this.auth)));
  readonly start = computed<NavItem | null>(() => {
    const path = landingFor(this.auth.currentUser()?.roles ?? []);
    return this.modules().find((m) => m.path === path) ?? this.modules()[0] ?? null;
  });
  readonly next = computed(() => (this.start()?.path === '/queue' ? this.work.waiting()[0] ?? null : null));
  readonly links = computed(() => this.modules().slice(0, 6));

  // ----- Figures -----

  readonly tiles = computed<Tile[]>(() => {
    const w = this.work;
    const out: Tile[] = [];
    const add = (source: { on(): boolean; value(): unknown; failed(): boolean }, t: Omit<Tile, 'failed' | 'value'> & { value: () => number }) => {
      if (source.on()) out.push({ ...t, value: source.value() === null ? null : t.value(), failed: source.failed() });
    };
    const booked = (w.appointments.value() ?? []).filter((a) => !gone(a));
    const waiting = w.waiting().length;
    const stage = (name: string) => w.lab.value()?.find((s) => s.stage === name)?.rows.length ?? 0;
    const labHas = (name: string) => !w.lab.on() ? false : w.lab.value() === null || w.lab.value()!.some((s) => s.stage === name);
    const scan = (...names: string[]) => (w.imaging.value() ?? []).filter((s) => names.includes(s.stage)).reduce((n, s) => n + s.rows.length, 0);
    const scanHas = (name: string) => !w.imaging.on() ? false : w.imaging.value() === null || w.imaging.value()!.some((s) => s.stage === name);
    const beds = (w.wards.value() ?? []).filter((x) => x.active).flatMap((x) => x.beds);

    add(w.appointments, { id: 'patients', label: 'Patients booked today', value: () => booked.length, icon: 'users', tone: 'brand', note: this.comparison(booked.length), path: this.dayPath() });
    if (!w.appointments.on() || !w.ownList()) {
      add(w.boards, { id: 'waiting', label: 'Waiting now', value: () => waiting, icon: 'queue', tone: 'teal', note: `${this.seen()} seen today`, path: '/queue' });
    }
    add(w.consultations, { id: 'sign', label: 'Consultations to sign', value: () => w.consultations.value()!.filter((c) => c.status === 'IN_PROGRESS').length, icon: 'file', tone: 'warning', note: 'Still open', path: '/consultations' });
    add(w.labReview, { id: 'review', label: 'Lab results to review', value: () => w.labReview.value()!.length, icon: 'flask', tone: 'brand', note: this.critical(w.labReview.value()?.filter((r) => r.critical).length ?? 0), path: '/consultations' });
    add(w.prescriptions, { id: 'prescriptions', label: 'Pending prescriptions', value: () => w.prescriptions.value()!.length, icon: 'pill', tone: 'warning', note: 'To verify or dispense', path: '/pharmacy' });
    if (labHas('collect')) add(w.lab, { id: 'collect', label: 'Specimens to collect', value: () => stage('collect'), icon: 'flask', tone: 'brand', note: 'Ordered, not collected', path: '/laboratory' });
    if (labHas('enter')) add(w.lab, { id: 'enter', label: 'Tests to result', value: () => stage('receive') + stage('enter'), icon: 'clock', tone: 'teal', note: 'To receive or enter', path: '/laboratory' });
    if (labHas('verify')) add(w.lab, { id: 'verify', label: 'Results to verify', value: () => stage('verify'), icon: 'check', tone: 'warning', note: 'Entered, not released', path: '/laboratory' });
    if (scanHas('requested')) add(w.imaging, { id: 'imaging', label: 'Imaging requests', value: () => scan('requested', 'scheduled', 'in-progress'), icon: 'scan', tone: 'brand', note: 'To schedule or scan', path: '/radiology' });
    if (scanHas('to-report')) add(w.imaging, { id: 'report', label: 'Studies to report', value: () => scan('to-report'), icon: 'file', tone: 'warning', note: 'Scanned, not reported', path: '/radiology' });
    add(w.invoices, { id: 'unpaid', label: 'Invoices to collect', value: () => w.invoices.value()!.filter((i) => i.status !== 'OPEN').length, icon: 'wallet', tone: 'warning', note: 'Issued or part paid', path: '/billing' });
    add(w.invoices, { id: 'open', label: 'Invoices to issue', value: () => w.invoices.value()!.filter((i) => i.status === 'OPEN').length, icon: 'file', tone: 'brand', note: 'Still open', path: '/billing' });
    add(w.stock, { id: 'expiring', label: 'Batches expiring', value: () => w.stock.value()!.filter((s) => s.available > 0 && (s.expired || s.expiringSoon)).length, icon: 'box', tone: 'warning', note: 'Expired or expiring soon', path: '/pharmacy/stock' });
    if (w.appointments.on()) add(w.appointments, { id: 'follow-up', label: 'Follow-up patients', value: () => w.followUps().length, icon: 'calendar', tone: 'teal', note: 'Booked today', path: this.dayPath() });
    add(w.wards, { id: 'beds', label: 'Free beds', value: () => beds.filter((b) => b.status === 'FREE').length, icon: 'bed', tone: 'teal', note: `of ${beds.length}`, path: '/wards' });
    add(w.bedRequests, { id: 'bed-requests', label: 'Waiting for a bed', value: () => w.bedRequests.value()!.length, icon: 'bed', tone: 'warning', note: 'Admission requested', path: '/wards' });
    add(w.tariffs, { id: 'tariffs', label: 'Prices to approve', value: () => w.tariffs.value()!.length, icon: 'tag', tone: 'warning', note: 'Proposed', path: '/catalogue' });
    add(w.grants, { id: 'grants', label: 'Accesses to review', value: () => w.grants.value()!.length, icon: 'shield', tone: 'warning', note: 'Emergency openings', path: '/access-reviews' });

    const shown = out.slice(0, this.seesRisk() ? 4 : 5);
    if (this.seesRisk()) {
      const source = w.boards.on() ? w.boards : w.inpatients;
      shown.push({
        id: 'emergency', label: 'Emergency alerts', value: source.value() === null ? null : w.risks().length, failed: this.riskFailed(),
        icon: 'alert', tone: 'danger', note: `${w.risks().filter((r) => r.level === 'High').length || 'No'} high risk`,
        path: w.risks()[0]?.path ?? (source === w.boards ? '/queue' : '/nursing')
      });
    }
    return shown;
  });

  readonly seesRisk = computed(() => this.work.boards.on() || this.work.inpatients.on());
  readonly riskFailed = computed(() => this.work.boards.failed() || this.work.inpatients.failed() || this.work.labReview.failed());
  private readonly seen = computed(() => (this.work.boards.value() ?? []).reduce((n, b) => n + b.servedToday, 0));

  readonly dayPath = computed(() => (this.work.ownList() ? '/queue' : '/appointments'));

  /** The list this person works from: their bookings, their queue, or their department's worklist. */
  readonly list = computed<WorkList | null>(() => {
    const w = this.work;
    const show = (title: string, path: string, empty: string, source: { loading(): boolean; failed(): boolean }, rows: WorkRow[]): WorkList => ({
      title, path, empty, loading: source.loading(), failed: source.failed(), rows: rows.slice(0, 5), more: rows.length - 5
    });
    const urgency = (p: string): Tone => (p === 'STAT' ? 'danger' : p === 'URGENT' ? 'warning' : 'brand');
    if (w.appointments.on()) {
      return show("Today's appointments", this.dayPath(), 'No appointments are booked for today.', w.appointments,
        [...(w.appointments.value() ?? [])].filter((a) => !gone(a)).map((a) => ({
          id: a.id, time: this.clock(a.start), title: w.nameOf(a.patientId), detail: words(a.type) + (w.ownList() ? '' : ` · ${a.doctorName}`),
          badge: this.status(a), tone: this.statusTone(a), path: this.readsPatients ? `/patients/${a.patientId}` : this.dayPath()
        })));
    }
    if (w.boards.on()) {
      return show('Waiting patients', '/queue', 'Nobody is waiting.', w.boards, w.waiting().map((t) => ({
        id: t.id, time: this.clock(t.issuedAt), title: w.nameOf(t.patientId), detail: `${t.number} · ${t.clinicName}`, path: '/queue',
        badge: t.triageLevel ? words(t.triageLevel) : 'Not triaged',
        tone: t.triageLevel === 'RED' ? 'danger' : t.triageLevel ? (t.triageLevel === 'ORANGE' ? 'warning' : 'teal') : 'brand'
      })));
    }
    if (w.lab.on()) {
      const names: Record<string, string> = { collect: 'To collect', receive: 'To receive', enter: 'To enter', verify: 'To verify' };
      return show('Laboratory worklist', '/laboratory', 'No test is waiting.', w.lab, (w.lab.value() ?? []).flatMap((s) => s.rows.map((r) => ({
        id: `${s.stage}-${r.id}`, time: this.clock(r.orderedAt), title: r.testName, detail: w.nameOf(r.patientId), badge: names[s.stage],
        tone: r.criticalPending ? 'danger' as const : urgency(r.priority), path: '/laboratory'
      }))));
    }
    if (w.imaging.on()) {
      return show('Imaging worklist', '/radiology', 'No examination is waiting.', w.imaging, (w.imaging.value() ?? []).flatMap((s) => s.rows.map((r) => ({
        id: `${s.stage}-${r.id}`, time: this.clock(r.scheduledAt ?? r.orderedAt), title: r.procedureName, detail: w.nameOf(r.patientId),
        badge: s.stage === 'to-report' ? 'To report' : words(r.status), tone: urgency(r.priority), path: '/radiology'
      }))));
    }
    if (w.prescriptions.on()) {
      return show('Pending prescriptions', '/pharmacy', 'No prescription is waiting.', w.prescriptions, (w.prescriptions.value() ?? []).map((p) => ({
        id: p.id, time: this.clock(p.prescribedAt), title: w.nameOf(p.patientId), detail: `${p.items} ${p.items === 1 ? 'medicine' : 'medicines'}${p.prescriberName ? ' · ' + p.prescriberName : ''}`,
        badge: p.toVerify ? 'To verify' : 'To dispense', tone: urgency(p.priority), path: '/pharmacy'
      })));
    }
    if (w.invoices.on()) {
      return show('Invoices', '/billing', 'No invoice is waiting.', w.invoices, (w.invoices.value() ?? []).map((i) => ({
        id: i.id, time: this.clock(i.issuedAt ?? i.createdAt), title: w.nameOf(i.patientId),
        detail: i.status === 'OPEN' ? `${i.lines} ${i.lines === 1 ? 'charge' : 'charges'}` : `${i.outstanding.toLocaleString('en-GB', { minimumFractionDigits: 2 })} ${i.currency ?? ''} due`,
        badge: words(i.status), tone: i.status === 'OPEN' ? 'brand' as const : 'warning' as const, path: '/billing'
      })));
    }
    if (w.stock.on()) {
      return show('Batches to check', '/pharmacy/stock', 'No batch is expired or expiring soon.', w.stock, (w.stock.value() ?? [])
        .filter((s) => s.available > 0 && (s.expired || s.expiringSoon)).map((s) => ({
          id: s.stockId, time: format(s.expiryDate.slice(0, 10), { day: '2-digit', month: 'short' }), title: s.medicineName, detail: `Batch ${s.batchNumber} · ${s.available} ${s.unitOfIssue}`,
          badge: s.expired ? 'Expired' : 'Expiring', tone: s.expired ? 'danger' as const : 'warning' as const, path: '/pharmacy/stock'
        })));
    }
    return null;
  });

  /** One picture of where the work stands, for the first kind of work this person has. */
  readonly chart = computed<Chart | null>(() => {
    const w = this.work;
    const state = (s: { loading(): boolean; failed(): boolean }) => ({ loading: s.loading(), failed: s.failed() });
    const count = (status: string) => w.tickets().filter((t) => t.status === status).length;
    if (w.boards.on()) {
      return { title: 'Patient queue status', path: '/queue', empty: 'Nobody has joined a queue today.', ...state(w.boards), slices: [
        { label: 'Waiting', count: count('WAITING') }, { label: 'Called', count: count('CALLED') },
        { label: 'In consultation', count: count('IN_ROOM') }, { label: 'Seen', count: this.seen() }] };
    }
    if (w.lab.on()) {
      const names: Record<string, string> = { collect: 'To collect', receive: 'To receive', enter: 'To enter', verify: 'To verify' };
      return { title: 'Tests by stage', path: '/laboratory', empty: 'No test is waiting.', ...state(w.lab),
        slices: (w.lab.value() ?? []).map((s) => ({ label: names[s.stage], count: s.rows.length })) };
    }
    if (w.imaging.on()) {
      const names: Record<string, string> = { requested: 'Requested', scheduled: 'Scheduled', 'in-progress': 'In progress', 'to-report': 'To report' };
      return { title: 'Examinations by stage', path: '/radiology', empty: 'No examination is waiting.', ...state(w.imaging),
        slices: (w.imaging.value() ?? []).map((s) => ({ label: names[s.stage], count: s.rows.length })) };
    }
    if (w.prescriptions.on()) {
      const rows = w.prescriptions.value() ?? [];
      return { title: 'Prescriptions by step', path: '/pharmacy', empty: 'No prescription is waiting.', ...state(w.prescriptions), slices: [
        { label: 'To verify', count: rows.filter((p) => p.toVerify > 0).length },
        { label: 'To dispense', count: rows.filter((p) => p.toVerify === 0).length }] };
    }
    if (w.invoices.on()) {
      const rows = w.invoices.value() ?? [];
      return { title: 'Unsettled invoices', path: '/billing', empty: 'No invoice is waiting.', ...state(w.invoices), slices: [
        { label: 'Open', count: rows.filter((i) => i.status === 'OPEN').length }, { label: 'Issued', count: rows.filter((i) => i.status === 'ISSUED').length },
        { label: 'Part paid', count: rows.filter((i) => i.status === 'PART_PAID').length }] };
    }
    if (w.wards.on()) {
      const beds = (w.wards.value() ?? []).filter((x) => x.active).flatMap((x) => x.beds);
      const of = (...s: string[]) => beds.filter((b) => s.includes(b.status)).length;
      return { title: 'Beds', path: '/wards', empty: 'No beds are set up.', ...state(w.wards), slices: [
        { label: 'Occupied', count: of('OCCUPIED') }, { label: 'Cleaning', count: of('CLEANING') },
        { label: 'Closed or isolated', count: of('ISOLATION', 'OUT_OF_SERVICE') }, { label: 'Free', count: of('FREE') }] };
    }
    return null;
  });

  /** Waits of the people still waiting, as of this minute. */
  readonly waits = computed(() => {
    if (!this.work.boards.value()) return null;
    const waits = this.work.waiting().map((t) => this.now().getTime() - new Date(t.issuedAt).getTime());
    return waits.length
      ? { average: duration(waits.reduce((a, b) => a + b, 0) / waits.length), longest: duration(Math.max(...waits)) }
      : { average: 'None waiting', longest: 'None waiting' };
  });

  readonly upcoming = computed(() => {
    const now = this.now().toISOString();
    return (this.work.appointments.value() ?? []).filter((a) => a.status === 'BOOKED' && a.start > now).slice(0, 4);
  });
  readonly recent = computed(() => [...(this.work.consultations.value() ?? [])]
    .sort((a, b) => b.startedAt.localeCompare(a.startedAt)).slice(0, 4));

  // ----- The calendar's day -----

  readonly today = computed(() => {
    this.now();
    return this.work.today();
  });
  readonly picked = signal<string | null>(null);
  readonly chosenDay = computed(() => this.picked() ?? this.today());
  private readonly otherDay = signal<{ date: string; rows: Appointment[] | null; failed: boolean } | null>(null);
  readonly daySchedule = computed(() => {
    const rows = this.chosenDay() === this.today() ? this.work.appointments.value() : this.otherDay()?.rows;
    return rows ? rows.filter((a) => !gone(a)) : null;
  });
  readonly dayFailed = computed(() => (this.chosenDay() === this.today() ? this.work.appointments.failed() : !!this.otherDay()?.failed));
  private dayLoad?: Subscription;

  constructor() {
    this.work.refreshIfOlderThan(20);
    effect(() => {
      const date = this.chosenDay();
      const other = date !== this.today() && this.work.appointments.on();
      untracked(() => {
        this.dayLoad?.unsubscribe();
        this.otherDay.set(other ? { date, rows: null, failed: false } : null);
        if (!other) return;
        this.dayLoad = this.work.quietly(this.work.appointmentsOn(date)).subscribe({
          next: (rows) => {
            this.otherDay.set({ date, rows, failed: false });
            this.work.lookUp(rows.map((a) => a.patientId));
          },
          error: () => this.otherDay.set({ date, rows: null, failed: true })
        });
      });
    });
  }

  ngOnDestroy(): void {
    clearInterval(this.clockTimer);
    clearInterval(this.loadTimer);
    this.dayLoad?.unsubscribe();
  }

  sourceState(s: { loading(): boolean; failed(): boolean }): { loading: boolean; failed: boolean } {
    return { loading: s.loading(), failed: s.failed() };
  }

  total(c: Chart): number {
    return c.slices.reduce((n, s) => n + s.count, 0);
  }

  roles(roles: string[]): string {
    return roles.map(roleName).join(' · ');
  }

  clock(instant: string): string {
    return clockTime(instant, this.work.zone());
  }

  /** The time alone for today, the day as well for before. */
  day(instant: string): string {
    const zone = this.work.zone();
    return localDate(new Date(instant), zone) === this.today() ? clockTime(instant, zone) : dayAndTime(instant, zone);
  }

  shortDay(date: string): string {
    return format(date, { weekday: 'short', day: 'numeric', month: 'short' });
  }

  since(instant: string): string {
    return ago(instant, this.now());
  }

  waited(instant: string): string {
    return duration(this.now().getTime() - new Date(instant).getTime());
  }

  letters(patientId: string): string {
    const p = this.work.patient(patientId);
    return p?.fullName ? initials(p.fullName) : '–';
  }

  status(a: Appointment): string {
    return a.status === 'IN_CONSULTATION' ? 'With doctor' : a.status === 'CHECKED_IN' ? 'Arrived' : words(a.status);
  }

  statusTone(a: Appointment): Tone {
    return a.status === 'COMPLETED' || a.status === 'CHECKED_IN' ? 'teal' : a.status === 'IN_CONSULTATION' ? 'warning' : 'brand';
  }

  private critical(n: number): string {
    return n ? `${n} critical` : 'None critical';
  }

  private comparison(today: number): string {
    const before = this.work.yesterday.value();
    if (!before) return 'At this facility';
    const change = today - before.filter((a) => !gone(a)).length;
    return change === 0 ? 'Same as yesterday' : `${Math.abs(change)} ${change > 0 ? 'more' : 'fewer'} than yesterday`;
  }
}
