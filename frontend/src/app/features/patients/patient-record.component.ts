import { CommonModule } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import { afterNextRender, ChangeDetectionStrategy, Component, computed, ElementRef, inject, Injector, input, signal, viewChild } from '@angular/core';
import { toObservable, toSignal } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { catchError, of, switchMap } from 'rxjs';
import { AuthService } from '../../core/auth/auth.service';
import { FacilityDirectory } from '../../core/organization/facility-directory.service';
import { PatientCardComponent } from '../../shared/barcode/patient-card.component';
import { printCardOnly } from '../../shared/barcode/print-card';
import { Patient } from '../../shared/models/api.models';
import { PatientService } from '../reception/patient.service';
import { CardIssue, CardIssueReason, PatientCard, REPLACEMENT_REASONS } from './card.models';
import { PlansPanelComponent } from '../plans/plans-panel.component';
import { PatientCardService } from './patient-card.service';
import { Appointment, dayAndTime, words } from '../appointments/appointment.models';
import { AppointmentService } from '../appointments/appointment.service';

const CARD_PRINTERS = ['RECEPTIONIST', 'MEDICAL_RECORDS', 'HOSPITAL_ADMIN'];

/**
 * A patient's record as reception sees it: who they are, their identifiers,
 * and their card. Printing is recorded first and printed second, so every card
 * in a patient's hand is in the history below, with who printed it and why.
 */
@Component({
    changeDetection: ChangeDetectionStrategy.Eager,
    selector: 'selam-patient-record',
    imports: [CommonModule, FormsModule, RouterLink, PatientCardComponent, PlansPanelComponent],
    template: `
    @if (mergedFrom()) {
      <div role="status" class="mb-4 bg-warning-soft border border-warning/40 rounded-card px-4 py-3 text-sm text-caution">
        The card that was scanned belongs to a record merged into this one. Use this record.
      </div>
    }

    @if (patient(); as p) {
      <div class="flex flex-wrap gap-5 items-start">
        <section class="flex-[999_1_520px] min-w-0 bg-white border border-line rounded-card p-6 flex flex-col gap-4">
          <div>
            <h1 class="text-xl font-bold" data-testid="patient-name">{{ p.fullName }}</h1>
            <div class="text-[13px] text-mute tabular-nums">
              {{ p.sex | titlecase }}@if (p.ageYears !== null && p.ageYears !== undefined) {, {{ p.ageYears }} years}
              @if (p.status !== 'ACTIVE') { <span class="font-bold text-critical">, {{ p.status | titlecase }}</span> }
            </div>
          </div>
          <dl class="grid grid-cols-[max-content_1fr] gap-x-6 gap-y-2 text-sm">
            @for (i of p.identifiers; track i.type + i.value) {
              <dt class="text-slate font-semibold">{{ identifierLabel(i.type) }}</dt>
              <dd class="tabular-nums">{{ i.value }}
                @if (i.facilityId) { <span class="text-mute">at {{ facilityName(i.facilityId) }}</span> }
              </dd>
            }
          </dl>
          <div class="flex flex-wrap gap-2">
            <a routerLink="/messages" [queryParams]="{ new: 1, patientId: p.id }" class="min-h-[34px] px-3 inline-flex items-center rounded-field border border-line text-xs font-semibold">Message a colleague</a>
            <a routerLink="/tasks" [queryParams]="{ new: 1, patientId: p.id }" class="min-h-[34px] px-3 inline-flex items-center rounded-field border border-line text-xs font-semibold">Give a task</a>
          </div>

          @if (canSeePlans) { <selam-treatment-plans [patientId]="p.id" [inCard]="true" /> }

          @if (canSeeAppointments) {
            <div class="border-t border-line pt-4 flex flex-col gap-2">
              <div class="flex items-center gap-3">
                <h2 class="text-[15px] font-bold mr-auto">Upcoming appointments</h2>
                @if (canBook && p.status === 'ACTIVE') {
                  <a routerLink="/appointments" [queryParams]="{ patientId: p.id }"
                     class="min-h-[34px] px-3 inline-flex items-center rounded-field border border-line text-xs font-semibold">
                    Book appointment
                  </a>
                }
              </div>
              @if (appointmentsFailed()) {
                <p class="text-sm text-slate">Appointments could not be loaded.</p>
              } @else if (appointments().length === 0) {
                <p class="text-sm text-slate">None booked.</p>
              }
              @for (a of appointments(); track a.id) {
                <p class="text-sm tabular-nums">
                  {{ when(a) }} · {{ a.doctorName }} · {{ a.departmentName }}{{ a.facilityName ? ', ' + a.facilityName : '' }}
                  <span class="text-slate">· {{ words(a.status) }}</span>
                </p>
              }
            </div>
          }
        </section>

        @if (canPrint) {
          <section class="flex-[1_1_360px] min-w-[320px] bg-white border border-line rounded-card p-6 flex flex-col gap-4">
            <h2 class="text-[15px] font-bold">Patient card</h2>

            @if (history().length === 0) {
              <p class="text-sm text-slate">No card has been printed for this patient.</p>
            } @else {
              <label class="flex flex-col gap-2">
                <span class="text-xs font-semibold text-slate">Why is a new card needed?</span>
                <select [(ngModel)]="replacementReason" name="reason"
                        class="min-h-[44px] px-3 border border-line rounded-field text-sm">
                  @for (r of reasons; track r.value) { <option [value]="r.value">{{ r.label }}</option> }
                </select>
              </label>
            }

            @if (error()) {
              <div role="alert" class="text-sm font-semibold text-critical">{{ error() }}</div>
            }

            <button type="button" (click)="print()" [disabled]="printing() || p.status === 'MERGED' || p.status === 'DECEASED'"
                    class="min-h-[44px] px-[18px] rounded-control bg-brand text-white text-sm font-bold disabled:opacity-60">
              {{ printing() ? 'Recording' : history().length === 0 ? 'Print first card' : 'Print replacement card' }}
            </button>

            @if (card(); as c) {
              <div #printArea>
                <selam-patient-card [value]="c" [facilityName]="facilityName(c.facilityId)"
                                    [mrnFacilityName]="c.mrnFacilityId ? facilityName(c.mrnFacilityId) : null" />
              </div>
              <p class="text-xs text-mute">Card {{ c.issueNumber }} recorded. If the printer failed, print a
                replacement and choose "Damaged or did not print".</p>
            }

            @if (history().length > 0) {
              <div>
                <h3 class="text-xs font-semibold text-slate mb-2">Cards printed</h3>
                <ul class="text-[13px] flex flex-col gap-1" data-testid="card-history">
                  @for (h of history(); track h.issueId) {
                    <li class="tabular-nums">Card {{ h.issueNumber }}, {{ reasonLabel(h.reason) }},
                      {{ h.issuedAt | date: 'd MMM y, HH:mm' }} at {{ facilityName(h.facilityId) }}</li>
                  }
                </ul>
              </div>
            }
          </section>
        }
      </div>
    } @else if (loadError()) {
      <div role="alert" class="bg-white border border-line rounded-card p-6 text-sm">{{ loadError() }}
        <a routerLink="/reception" class="font-semibold underline ml-2">Back to patients</a>
      </div>
    }
  `
})
export class PatientRecordComponent {
  /** Route parameters, bound by the router. */
  readonly id = input.required<string>();
  readonly mergedFrom = input<string | undefined>();

  private readonly patients = inject(PatientService);
  private readonly cards = inject(PatientCardService);
  private readonly directory = inject(FacilityDirectory);
  private readonly injector = inject(Injector);
  private readonly auth = inject(AuthService);
  private readonly bookings = inject(AppointmentService);
  private readonly printArea = viewChild<ElementRef<HTMLElement>>('printArea');

  readonly canPrint = CARD_PRINTERS.some((r) => this.auth.hasRole(r));
  readonly canBook = this.auth.hasPermission('appointment.manage');
  readonly canSeeAppointments = this.canBook || this.auth.hasPermission('queue.manage');
  readonly canSeePlans = this.auth.hasPermission('encounter.document') || this.auth.hasPermission('encounter.sign');
  readonly appointments = signal<Appointment[]>([]);
  readonly appointmentsFailed = signal(false);
  readonly words = words;
  when(a: Appointment): string { return dayAndTime(a.start, a.timeZone); }
  readonly reasons = REPLACEMENT_REASONS;
  replacementReason: CardIssueReason = 'LOST';

  readonly loadError = signal<string | null>(null);
  readonly error = signal<string | null>(null);
  readonly printing = signal(false);
  readonly card = signal<PatientCard | null>(null);
  readonly history = signal<CardIssue[]>([]);

  readonly patient = toSignal<Patient | null>(
    toObservable(this.id).pipe(
      switchMap((id) => {
        this.card.set(null);
        this.loadHistory(id);
        this.loadAppointments(id);
        return this.patients.findById(id).pipe(
          catchError((e: HttpErrorResponse) => {
            this.loadError.set(
              e.status === 403 ? 'This record belongs to another branch.' : 'This record could not be opened.');
            return of(null);
          })
        );
      })
    ),
    { initialValue: null }
  );

  readonly hasCard = computed(() => this.history().length > 0);

  print(): void {
    const reason: CardIssueReason = this.hasCard() ? this.replacementReason : 'FIRST';
    this.error.set(null);
    this.printing.set(true);
    this.cards.issue(this.id(), reason).subscribe({
      next: (card) => {
        this.printing.set(false);
        this.card.set(card);
        this.loadHistory(this.id());
        // Print once the card is on the page. Only the card is printed, at card size.
        afterNextRender(() => {
          const printed = this.printArea()?.nativeElement.querySelector<HTMLElement>('.patient-card');
          if (printed) printCardOnly(printed);
        }, { injector: this.injector });
      },
      error: (e: HttpErrorResponse) => {
        this.printing.set(false);
        this.error.set(e.error?.error?.message ?? 'The card could not be recorded, so it was not printed.');
        this.loadHistory(this.id());
      }
    });
  }

  private loadAppointments(id: string): void {
    this.appointments.set([]);
    this.appointmentsFailed.set(false);
    if (!this.canSeeAppointments) return;
    this.bookings.ofPatient(id).subscribe({
      next: (list) => this.appointments.set(list.filter((a) => a.status === 'BOOKED' || a.status === 'CHECKED_IN')),
      error: () => this.appointmentsFailed.set(true)
    });
  }

  private loadHistory(id: string): void {
    if (!this.canPrint) return;
    this.cards.history(id).subscribe({ next: (h) => this.history.set(h), error: () => this.history.set([]) });
  }

  facilityName(id: string): string {
    return this.directory.nameOf(id) ?? `Facility ${id.slice(0, 8)}`;
  }

  identifierLabel(type: string): string {
    return ({ MRN: 'MRN', MASTER: 'Card number', FAYDA: 'Fayda national ID' } as Record<string, string>)[type] ?? type;
  }

  reasonLabel(reason: CardIssueReason): string {
    return reason === 'FIRST' ? 'first card' : (REPLACEMENT_REASONS.find((r) => r.value === reason)?.label ?? reason).toLowerCase();
  }
}
