import { ChangeDetectionStrategy, Component, computed, input, signal } from '@angular/core';

export interface Slice { label: string; count: number; }

/**
 * In this order for every chart: neighbours stay apart for colour-blind readers, around the ring too.
 * The legend carries the names and numbers, so the colours never have to.
 */
const COLOURS = ['#1677E8', '#C9820C', '#8B6FD6', '#16A6A0'];

/** Parts of a whole, four at most, with the numbers beside them. Pointing at a part or its row picks it out. */
@Component({
  changeDetection: ChangeDetectionStrategy.Eager,
  selector: 'selam-donut',
  template: `
    <div class="flex flex-wrap items-center justify-center gap-x-5 gap-y-4">
      <div class="relative w-[124px] h-[124px] shrink-0">
        <svg viewBox="0 0 120 120" class="w-full h-full -rotate-90" aria-hidden="true">
          <circle cx="60" cy="60" r="48" fill="none" stroke="#E8EDF3" stroke-width="16"></circle>
          @for (a of arcs(); track a.label) {
            <circle cx="60" cy="60" r="48" fill="none" [attr.stroke]="a.colour" [attr.stroke-width]="over() === a.label ? 20 : 16"
                    [attr.stroke-dasharray]="a.dash" [attr.stroke-dashoffset]="a.offset" class="transition-[stroke-width] duration-150"
                    pointer-events="stroke" (mouseenter)="over.set(a.label)" (mouseleave)="over.set(null)"></circle>
          }
        </svg>
        <div class="absolute inset-0 flex flex-col items-center justify-center pointer-events-none">
          <span class="text-[11px] text-mute max-w-[72px] text-center leading-tight">{{ over() ?? 'Total' }}</span>
          <span class="text-[22px] font-bold leading-tight">{{ shown() }}</span>
        </div>
      </div>
      <table class="flex-1 min-w-[150px] text-[12px]">
        <caption class="sr-only">{{ name() }}</caption>
        <tbody>
          @for (r of rows(); track r.label) {
            <tr (mouseenter)="over.set(r.label)" (mouseleave)="over.set(null)">
              <th scope="row" class="py-1.5 font-normal text-left text-slate">
                <span class="inline-block w-2.5 h-2.5 rounded-[3px] mr-2 align-[-1px]" [style.background]="r.colour"></span>{{ r.label }}
              </th>
              <td class="py-1.5 text-right tabular-nums whitespace-nowrap"><b class="font-semibold">{{ r.count }}</b>
                <span class="text-mute ml-1">({{ r.percent }}%)</span></td>
            </tr>
          }
        </tbody>
      </table>
    </div>
  `
})
export class DonutComponent {
  readonly slices = input.required<Slice[]>();
  readonly name = input.required<string>();
  readonly over = signal<string | null>(null);

  readonly total = computed(() => this.slices().reduce((n, s) => n + s.count, 0));
  readonly shown = computed(() => this.slices().find((s) => s.label === this.over())?.count ?? this.total());
  readonly rows = computed(() => this.slices().map((s, i) => ({
    ...s, colour: COLOURS[i], percent: this.total() ? Math.round((s.count / this.total()) * 100) : 0
  })));
  readonly arcs = computed(() => {
    const round = 2 * Math.PI * 48;
    const parts = this.rows().filter((r) => r.count > 0);
    const gap = parts.length > 1 ? 2.5 : 0;
    let at = 0;
    return parts.map((r) => {
      const length = (r.count / this.total()) * round;
      const arc = { ...r, dash: `${Math.max(length - gap, 1)} ${round}`, offset: -at };
      at += length;
      return arc;
    });
  });
}
