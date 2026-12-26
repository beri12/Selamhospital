import { CommonModule } from '@angular/common';
import { ChangeDetectionStrategy, Component, computed, Input, signal } from '@angular/core';
import { PatientCard } from '../../features/patients/card.models';
import { code128Path } from './code128';
import { qrPath } from './qr';

/**
 * The printed card, at ID-1 size (85.6 by 54 mm, a bank card). The Code 128
 * barcode is for the one-dimensional scanners on reception desks; the QR code
 * is for phone cameras. Both carry the master identifier only, so a lost card
 * tells a finder nothing that is not printed on it.
 */
@Component({
    changeDetection: ChangeDetectionStrategy.Eager,
    selector: 'selam-patient-card',
    imports: [CommonModule],
    template: `
    <div class="patient-card" data-testid="patient-card">
      <div class="flex items-start gap-[2mm]">
        <div class="flex-1 min-w-0">
          <div class="text-[2.6mm] font-bold uppercase tracking-wide text-brand-deep">{{ facilityName }}</div>
          <div class="text-[4mm] font-bold leading-tight mt-[1mm] break-words">{{ c().fullName }}</div>
          <div class="text-[2.8mm] mt-[1mm] tabular-nums">
            {{ sexLabel() }}@if (c().dateOfBirth) {, born {{ c().dateOfBirth | date: 'd MMM y' }}@if (c().dateOfBirthEstimated) { (estimated)}}
          </div>
          @if (c().mrn) {
            <div class="text-[2.8mm] mt-[1mm] tabular-nums">{{ mrnText() }}
              @if (mrnFacilityName) { <span class="text-[2.4mm]">({{ mrnFacilityName }})</span> }
            </div>
          }
        </div>
        <svg class="qr" [attr.viewBox]="'0 0 ' + qr().modules + ' ' + qr().modules" shape-rendering="crispEdges"
             role="img" [attr.aria-label]="'QR code ' + c().masterIdentifier">
          <rect width="100%" height="100%" fill="#fff"></rect>
          <path [attr.d]="qr().d" fill="#000"></path>
        </svg>
      </div>
      <div class="mt-auto">
        <svg class="bars" [attr.viewBox]="'0 0 ' + bars().modules + ' 40'" preserveAspectRatio="none"
             shape-rendering="crispEdges" role="img" [attr.aria-label]="'Barcode ' + c().masterIdentifier">
          <rect width="100%" height="100%" fill="#fff"></rect>
          <path [attr.d]="bars().d" fill="#000"></path>
        </svg>
        <div class="flex justify-between text-[2.6mm] tabular-nums">
          <span class="font-bold tracking-[0.3mm]">{{ c().masterIdentifier }}</span>
          <span>Card {{ c().issueNumber }}, {{ c().issuedAt | date: 'd MMM y' }}</span>
        </div>
      </div>
    </div>
  `,
    styles: [`
    .patient-card {
      width: 85.6mm; height: 54mm; box-sizing: border-box; padding: 3mm 3.5mm;
      display: flex; flex-direction: column; background: #fff; color: #000;
      border: 0.3mm solid #C9D3D6; border-radius: 3mm; overflow: hidden;
    }
    .qr { width: 19mm; height: 19mm; flex: none; }
    .bars { width: 100%; height: 9mm; display: block; }
  `]
})
export class PatientCardComponent {
  private readonly card = signal<PatientCard | null>(null);

  @Input({ required: true }) set value(card: PatientCard) {
    this.card.set(card);
  }
  @Input() facilityName = '';
  @Input() mrnFacilityName: string | null = null;

  readonly c = computed(() => this.card()!);
  readonly bars = computed(() => code128Path(this.c().masterIdentifier, 40));
  readonly qr = computed(() => qrPath(this.c().masterIdentifier));
  /** Today's MRNs already read MRN-000123; anything else gets the label. */
  readonly mrnText = computed(() => {
    const mrn = this.c().mrn ?? '';
    return mrn.toUpperCase().startsWith('MRN') ? mrn : `MRN ${mrn}`;
  });
  readonly sexLabel = computed(() => {
    const sex = this.c().sex;
    return sex === 'FEMALE' ? 'Female' : sex === 'MALE' ? 'Male' : 'Sex not recorded';
  });
}
