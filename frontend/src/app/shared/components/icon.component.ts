import { ChangeDetectionStrategy, Component, Input } from '@angular/core';
import { ICONS, IconName } from '../../core/navigation';

/** An outline icon from the workstation's set. Decorative: the text beside it says what it is. */
@Component({
  changeDetection: ChangeDetectionStrategy.Eager,
  selector: 'selam-icon',
  standalone: true,
  template: `
    <svg [attr.width]="size" [attr.height]="size" viewBox="0 0 24 24" fill="none" stroke="currentColor"
         stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
      <path [attr.d]="path"></path>
    </svg>
  `,
  host: { class: 'inline-flex shrink-0' }
})
export class IconComponent {
  @Input({ required: true }) name!: IconName;
  @Input() size = 20;

  get path(): string {
    return ICONS[this.name];
  }
}
