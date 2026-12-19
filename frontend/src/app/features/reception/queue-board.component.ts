import { CommonModule } from '@angular/common';
import { Component, signal } from '@angular/core';

interface Ticket {
  ticket: string;
  name: string;
  detail: string;
  waitMinutes: number;
  triage: 'RED' | 'ORANGE' | 'YELLOW' | 'GREEN';
}

/**
 * The live queue board. Sorted by triage first and then arrival, which is the
 * order the index in the appointment migration is built for.
 */
@Component({
  selector: 'selam-queue-board',
  standalone: true,
  imports: [CommonModule],
  template: `
    <div class="grid grid-cols-3 gap-4">
      @for (column of columns(); track column.title) {
        <section class="flex flex-col gap-3">
          <div class="flex items-center justify-between pb-2 border-b-2" [style.border-color]="column.accent">
            <span class="text-[13px] font-bold">{{ column.title }}</span>
            <span class="text-xs font-bold text-white rounded-full px-2.5 py-0.5 tabular-nums"
                  [style.background]="column.accent">{{ column.tickets.length }}</span>
          </div>

          @for (t of column.tickets; track t.ticket) {
            <article class="border rounded-[11px] p-3.5 flex flex-col gap-2 bg-white"
                     [class.border-l-4]="true"
                     [style.border-left-color]="triageColour(t.triage)">
              <div class="flex items-baseline justify-between">
                <span class="font-display text-[17px] font-bold tabular-nums">{{ t.ticket }}</span>
                <span class="text-[11.5px] text-mute tabular-nums">{{ t.waitMinutes }} min</span>
              </div>
              <div class="text-[13.5px] font-semibold">{{ t.name }}</div>
              <div class="text-xs text-mute">{{ t.detail }}</div>
            </article>
          }
        </section>
      }
    </div>
  `
})
export class QueueBoardComponent {
  readonly columns = signal([
    {
      title: 'Waiting',
      accent: '#1C5D99',
      tickets: [
        { ticket: 'GM 047', name: 'Alemitu Negash', detail: 'Chest pain, triaged 10:48', waitMinutes: 4, triage: 'RED' },
        { ticket: 'GM 046', name: 'Sara Tesfaye', detail: 'Fever, three days', waitMinutes: 18, triage: 'ORANGE' }
      ] as Ticket[]
    },
    { title: 'Called', accent: '#B8651B', tickets: [] as Ticket[] },
    { title: 'In consultation', accent: '#0B6E6A', tickets: [] as Ticket[] }
  ]);

  triageColour(level: Ticket['triage']): string {
    return { RED: '#B3261E', ORANGE: '#B8651B', YELLOW: '#B8651B', GREEN: '#1F7A43' }[level];
  }
}
