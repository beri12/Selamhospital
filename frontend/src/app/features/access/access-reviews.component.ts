import { CommonModule } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, inject, OnInit, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { AppointmentService } from '../appointments/appointment.service';
import { BreakGlassGrant, CareAccessService } from './care-access.service';

/**
 * The medical director's queue of emergency openings, oldest first, each to
 * be reviewed within one working day. Nobody reviews their own.
 */
@Component({
    changeDetection: ChangeDetectionStrategy.Eager,
    selector: 'selam-access-reviews',
    imports: [CommonModule, FormsModule],
    template: `
    <div class="flex flex-col gap-5 max-w-4xl">
      <div class="flex flex-wrap items-center gap-3">
        <h1 class="font-display text-2xl font-bold mr-auto">Emergency access reviews</h1>
        <label class="text-sm flex items-center gap-2">
          <input type="checkbox" [(ngModel)]="showAll" (change)="load()" /> Include reviewed
        </label>
      </div>
      @if (error()) {
        <p role="alert" class="text-sm text-critical">{{ error() }}</p>
      }
      @if (grants().length === 0) {
        <p class="text-sm text-slate">Nothing is waiting for review.</p>
      }
      <ul class="flex flex-col gap-3" aria-label="Emergency accesses">
        @for (g of grants(); track g.id) {
          <li class="bg-white border border-line rounded-card p-5 flex flex-col gap-2">
            <div class="flex flex-wrap items-baseline gap-x-3">
              <span class="font-bold">{{ g.userName ?? 'Unnamed user' }}</span>
              <span class="text-sm text-slate">opened {{ names()[g.patientId] ?? 'a patient' }}'s record</span>
              <span class="text-sm text-slate">{{ g.openedAt | date: 'd MMM y, HH:mm' }} to {{ g.expiresAt | date: 'HH:mm' }}</span>
            </div>
            <p class="text-sm"><span class="font-semibold">Reason:</span> {{ g.reason }}</p>
            @if (g.reviewOutcome) {
              <p class="text-sm" [class.text-critical]="g.reviewOutcome === 'INAPPROPRIATE'">
                {{ g.reviewOutcome === 'APPROPRIATE' ? 'Appropriate' : 'Not appropriate' }}, reviewed by {{ g.reviewedByName }}
                {{ g.reviewNote ? ': ' + g.reviewNote : '' }}
              </p>
            } @else {
              <label [for]="'note-' + g.id" class="text-sm font-semibold">Review note</label>
              <textarea [id]="'note-' + g.id" [(ngModel)]="notes[g.id]" rows="2" maxlength="1000"
                        class="px-3 py-2 border border-line rounded-field text-sm"></textarea>
              <div class="flex gap-2">
                <button type="button" (click)="review(g, 'APPROPRIATE')" [disabled]="busy()"
                        class="min-h-[40px] px-3 rounded-field bg-brand text-white text-sm font-bold disabled:opacity-50">
                  Appropriate
                </button>
                <button type="button" (click)="review(g, 'INAPPROPRIATE')" [disabled]="busy() || !(notes[g.id] || '').trim()"
                        class="min-h-[40px] px-3 rounded-field border border-critical text-critical text-sm font-bold disabled:opacity-50">
                  Not appropriate
                </button>
              </div>
            }
          </li>
        }
      </ul>
    </div>
  `
})
export class AccessReviewsComponent implements OnInit {
  private readonly access = inject(CareAccessService);
  private readonly patients = inject(AppointmentService);

  readonly grants = signal<BreakGlassGrant[]>([]);
  readonly names = signal<Record<string, string>>({});
  readonly busy = signal(false);
  readonly error = signal<string | null>(null);
  readonly notes: Record<string, string> = {};
  showAll = false;

  ngOnInit(): void {
    this.load();
  }

  load(): void {
    this.access.grants(!this.showAll).subscribe({
      next: (list) => {
        this.grants.set(list);
        this.patients.patients(list.map((g) => g.patientId)).subscribe({
          next: (m) => this.names.set(Object.fromEntries([...m].map(([id, p]) => [id, p.restricted ? 'a restricted patient' : (p.fullName ?? 'a patient')]))),
          error: () => undefined
        });
      },
      error: (err: HttpErrorResponse) => this.error.set(err.error?.error?.message ?? 'The list could not be loaded.')
    });
  }

  review(g: BreakGlassGrant, outcome: 'APPROPRIATE' | 'INAPPROPRIATE'): void {
    this.busy.set(true);
    this.error.set(null);
    this.access.review(g.id, outcome, this.notes[g.id] ?? '').subscribe({
      next: () => {
        this.busy.set(false);
        this.load();
      },
      error: (err: HttpErrorResponse) => {
        this.busy.set(false);
        this.error.set(err.error?.error?.message ?? 'The review was not recorded.');
      }
    });
  }
}
