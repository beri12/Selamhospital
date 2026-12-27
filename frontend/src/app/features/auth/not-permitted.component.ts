import { CommonModule } from '@angular/common';
import { ChangeDetectionStrategy, Component } from '@angular/core';

/** The blocked state from the design canvas, with the route out rather than a dead end. */
@Component({
    changeDetection: ChangeDetectionStrategy.Eager,
    selector: 'selam-not-permitted',
    imports: [CommonModule],
    template: `
    <div class="max-w-lg mx-auto bg-white border border-line rounded-card p-8 text-center flex flex-col items-center gap-3">
      <div class="w-[60px] h-[60px] rounded-full bg-warning-soft flex items-center justify-center">
        <svg width="26" height="26" viewBox="0 0 24 24" fill="none" stroke="#B8651B" stroke-width="1.9" aria-hidden="true">
          <rect x="5" y="10" width="14" height="10" rx="2"></rect><path d="M8 10V7a4 4 0 018 0v3"></path>
        </svg>
      </div>
      <h1 class="text-base font-bold">You do not have access to this screen</h1>
      <p class="text-sm text-slate leading-relaxed">
        Your role does not include this area at this facility. Ask the hospital administrator to assign it.
      </p>
    </div>
  `
})
export class NotPermittedComponent {}
