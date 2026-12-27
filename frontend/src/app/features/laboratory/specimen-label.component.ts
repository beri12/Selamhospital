import { CommonModule } from '@angular/common';
import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';
import { code128Path } from '../../shared/barcode/code128';
import { PRIORITY_NAME, TubeLabel } from './laboratory.models';

/**
 * One tube's label, 50 by 25 mm. The barcode is Code 128 with bars of a
 * quarter millimetre, two dots of a common 203 dpi label printer, so its edges
 * stay sharp. The name wraps rather than being cut, because it is read back
 * against the patient.
 */
@Component({
    changeDetection: ChangeDetectionStrategy.OnPush,
    selector: 'selam-specimen-label',
    imports: [CommonModule],
    template: `
    <div class="specimen-label" [attr.aria-label]="'Label ' + l().barcode">
      <div class="name">{{ l().patientName }}</div>
      <div>{{ who() }}</div>
      <svg [style.width.mm]="width()" [attr.viewBox]="'0 0 ' + bars().modules + ' 40'" preserveAspectRatio="none"
           shape-rendering="crispEdges" role="img" [attr.aria-label]="'Barcode ' + l().barcode">
        <path [attr.d]="bars().d" fill="#000"></path>
      </svg>
      <div class="foot"><strong>{{ l().barcode }}</strong><span>{{ taken() }}</span></div>
      <div class="test">{{ l().priority === 'ROUTINE' ? '' : priorityName[l().priority] + ' · ' }}{{ l().testName }} · {{ l().specimenType }}</div>
    </div>
  `,
    styles: [`
    .specimen-label {
      width: 50mm; height: 25mm; box-sizing: border-box; padding: 1mm 1.5mm; overflow: hidden;
      display: flex; flex-direction: column; justify-content: space-between;
      background: #fff; color: #000; font-size: 2.1mm; line-height: 1.15;
    }
    .name { font-size: 2.8mm; font-weight: 700; }
    svg { height: 8mm; display: block; flex: none; align-self: center; max-width: 100%; }
    .foot { display: flex; justify-content: space-between; font-variant-numeric: tabular-nums; }
    .test { white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
  `]
})
export class SpecimenLabelComponent {
  readonly l = input.required<TubeLabel>({ alias: 'label' });
  readonly zone = input<string | undefined>();
  readonly priorityName = PRIORITY_NAME;

  readonly bars = computed(() => code128Path(this.l().barcode, 40, 10, true));
  readonly width = computed(() => this.bars().modules * 0.25);
  readonly who = computed(() => {
    const l = this.l();
    const born = l.dateOfBirth?.split('-').reverse().join('/');
    return [born ? `Born ${born}` : null, l.sex === 'FEMALE' ? 'F' : l.sex === 'MALE' ? 'M' : null, l.mrn].filter(Boolean).join(' · ');
  });
  readonly taken = computed(() => new Intl.DateTimeFormat('en-GB', {
    day: '2-digit', month: '2-digit', hour: '2-digit', minute: '2-digit', timeZone: this.zone()
  }).format(new Date(this.l().collectedAt)));
}
