import { HttpErrorResponse } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, ElementRef, inject, signal, viewChild } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router } from '@angular/router';
import { PatientCardService } from './patient-card.service';

/**
 * Scan to open. A desk scanner types the card number and presses Enter, so
 * this is a text field: it works the same with a scanner, a keyboard, or a
 * number read out over the phone. A misread number is refused by the server's
 * check character, never opened as someone else.
 */
@Component({
    changeDetection: ChangeDetectionStrategy.Eager,
    selector: 'selam-card-scan',
    imports: [FormsModule],
    template: `
    <form (ngSubmit)="open()" class="relative flex items-center gap-2" role="search">
      <label class="sr-only" for="card-scan">Scan or type a card number</label>
      <input #field id="card-scan" name="card" [(ngModel)]="value" autocomplete="off" spellcheck="false"
             placeholder="Scan or type card number" [disabled]="busy()"
             class="min-h-[40px] w-[250px] px-3 border border-line rounded-field text-[13px] tabular-nums uppercase">
      <button type="submit" [disabled]="busy() || !value.trim()"
              class="min-h-[40px] px-3 rounded-field border border-line text-[13px] font-semibold text-slate disabled:opacity-60">
        Open
      </button>
      @if (error()) {
        <div role="alert" class="absolute top-full left-0 mt-1 z-40 w-[320px] bg-white border border-critical rounded-field px-3 py-2 text-xs font-semibold text-critical shadow-sm">
          {{ error() }}
        </div>
      }
    </form>
  `
})
export class CardScanComponent {
  private readonly cards = inject(PatientCardService);
  private readonly router = inject(Router);
  private readonly field = viewChild<ElementRef<HTMLInputElement>>('field');

  value = '';
  readonly busy = signal(false);
  readonly error = signal<string | null>(null);

  open(): void {
    const scanned = this.value.trim();
    if (!scanned) return;
    this.busy.set(true);
    this.error.set(null);
    this.cards.lookup(scanned).subscribe({
      next: (found) => {
        this.busy.set(false);
        this.value = '';
        this.router.navigate(['/patients', found.id],
          { queryParams: found.mergedFromId ? { mergedFrom: found.mergedFromId } : {} });
      },
      error: (e: HttpErrorResponse) => {
        this.busy.set(false);
        this.error.set(e.status === 0 ? 'The server cannot be reached.'
          : e.error?.error?.message ?? 'That card number could not be opened.');
        // Ready for the next scan: select what is there so it is replaced.
        setTimeout(() => this.field()?.nativeElement.select());
      }
    });
  }
}
