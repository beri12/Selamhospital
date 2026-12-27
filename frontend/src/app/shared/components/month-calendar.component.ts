import { ChangeDetectionStrategy, Component, computed, input, linkedSignal, model } from '@angular/core';
import { addMonths, format, monthDays } from '../../core/work/dates';
import { IconComponent } from './icon.component';

/** A month to pick a day from. Dates are the facility's local dates, never the workstation's. */
@Component({
  changeDetection: ChangeDetectionStrategy.Eager,
  selector: 'selam-month-calendar',
  imports: [IconComponent],
  template: `
    <div class="flex items-center gap-1 mb-3">
      <h2 class="text-[15px] font-bold mr-auto" aria-live="polite">{{ title() }}</h2>
      <button type="button" (click)="move(-1)" aria-label="Previous month" class="w-8 h-8 rounded-lg text-slate flex items-center justify-center hover:bg-brand-soft"><selam-icon name="chevron-left" [size]="16" /></button>
      <button type="button" (click)="move(1)" aria-label="Next month" class="w-8 h-8 rounded-lg text-slate flex items-center justify-center hover:bg-brand-soft"><selam-icon name="chevron-right" [size]="16" /></button>
      <button type="button" (click)="toToday()" aria-label="Go to today" title="Today" class="w-8 h-8 rounded-full bg-brand-soft text-brand-deep flex items-center justify-center hover:brightness-95"><selam-icon name="calendar" [size]="15" /></button>
    </div>
    <div class="grid grid-cols-7 text-center">
      @for (d of ['Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat', 'Sun']; track d) {
        <span class="text-[10.5px] font-semibold text-mute pb-1.5" aria-hidden="true">{{ d }}</span>
      }
      @for (d of days(); track d) {
        <button type="button" (click)="selected.set(d)" [attr.aria-label]="full(d)" [attr.aria-pressed]="d === selected()"
                [attr.aria-current]="d === today() ? 'date' : null"
                class="mx-auto my-0.5 w-8 h-8 rounded-full text-[12px] tabular-nums transition-colors"
                [class]="d === selected() ? 'bg-brand text-white font-bold'
                  : d === today() ? 'ring-1 ring-inset ring-brand text-brand-deep font-bold hover:bg-brand-soft'
                  : d.slice(0, 7) === month().slice(0, 7) ? 'text-ink hover:bg-brand-soft' : 'text-mute hover:bg-brand-soft'">{{ +d.slice(8) }}</button>
      }
    </div>
  `
})
export class MonthCalendarComponent {
  readonly today = input.required<string>();
  readonly selected = model.required<string>();
  readonly month = linkedSignal(() => this.selected());

  readonly title = computed(() => format(`${this.month().slice(0, 7)}-01`, { month: 'long', year: 'numeric' }));
  readonly days = computed(() => monthDays(this.month()));

  move(months: number): void {
    this.month.set(addMonths(this.month(), months));
  }

  toToday(): void {
    this.selected.set(this.today());
    this.month.set(this.today());
  }

  full(date: string): string {
    return format(date, { weekday: 'long', day: 'numeric', month: 'long', year: 'numeric' });
  }
}
