import { CommonModule } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, EventEmitter, inject, Input, Output, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { BreakGlassGrant, CareAccessService } from './care-access.service';

/**
 * Shown when the user is not in the patient's care team. Opening the record
 * in an emergency needs a written reason; it lasts sixty minutes, every view
 * is recorded, and a medical director reviews it.
 */
@Component({
    changeDetection: ChangeDetectionStrategy.Eager,
    selector: 'selam-break-glass',
    imports: [CommonModule, FormsModule],
    template: `
    @if (grant(); as g) {
      <p role="alert" class="text-sm font-semibold text-caution bg-warning-soft border border-warning/40 rounded-field px-4 py-3">
        Emergency access until {{ g.expiresAt | date: 'HH:mm' }}. Every view is recorded and will be reviewed.
      </p>
    } @else {
      <section aria-label="Emergency access" class="bg-white border border-warning/40 rounded-card p-5 flex flex-col gap-3">
        <h2 class="text-base font-bold">You are not in this patient's care team here</h2>
        <p class="text-sm text-slate leading-relaxed">
          The record opens to the clinicians caring for the patient. In an emergency you can open it for sixty minutes.
          Your reason is kept, every view is recorded, and a medical director reviews it.
        </p>
        <label for="bg-reason" class="text-sm font-semibold">Why do you need the record now?</label>
        <textarea id="bg-reason" [(ngModel)]="reason" rows="3" maxlength="1000"
                  class="px-3 py-2 border border-line rounded-field text-sm"></textarea>
        <p class="text-xs text-slate">At least twenty characters.</p>
        <button type="button" (click)="open()" [disabled]="busy() || reason.trim().length < 20"
                class="self-start min-h-[44px] px-4 rounded-field bg-caution text-white font-bold disabled:opacity-50">
          Open in an emergency
        </button>
        @if (error()) {
          <p role="alert" class="text-sm text-critical">{{ error() }}</p>
        }
      </section>
    }
  `
})
export class BreakGlassComponent {
  @Input({ required: true }) patientId!: string;
  @Output() readonly opened = new EventEmitter<BreakGlassGrant>();

  private readonly access = inject(CareAccessService);
  readonly busy = signal(false);
  readonly error = signal<string | null>(null);
  readonly grant = signal<BreakGlassGrant | null>(null);
  reason = '';

  open(): void {
    this.busy.set(true);
    this.error.set(null);
    this.access.open(this.patientId, this.reason.trim()).subscribe({
      next: (g) => {
        this.busy.set(false);
        this.grant.set(g);
        this.opened.emit(g);
      },
      error: (err: HttpErrorResponse) => {
        this.busy.set(false);
        this.error.set((err.error?.error?.message as string | undefined) ?? 'Emergency access could not be opened.');
      }
    });
  }
}
