import { Component } from '@angular/core';

/**
 * The live queue board.
 *
 * The appointment service has its queue tables (sorted by triage and then
 * arrival) but no API yet, so this screen says so rather than showing patients.
 * It previously rendered invented patients, which must never reach a ward.
 */
@Component({
  selector: 'selam-queue-board',
  standalone: true,
  template: `
    <div class="flex flex-col gap-4">
      <h1 class="font-display text-2xl font-bold">Queue</h1>
      <div class="bg-white border border-line rounded-card p-7 max-w-xl flex flex-col gap-2">
        <h2 class="text-base font-bold">The queue is not available yet</h2>
        <p class="text-sm text-slate leading-relaxed">
          Check-in and the live queue arrive with the appointment service. Until then,
          follow the facility's paper queue.
        </p>
      </div>
    </div>
  `
})
export class QueueBoardComponent {}
