import { CommonModule } from '@angular/common';
import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { SyncQueueService } from '../../core/sync-queue.service';

/**
 * The sync chip. It sits in the top bar of every screen that commits a clinical
 * or financial transaction, so a user never has to guess whether their work has
 * left the building.
 */
@Component({
    changeDetection: ChangeDetectionStrategy.Eager,
    selector: 'selam-sync-chip',
    imports: [CommonModule],
    template: `
    <span class="inline-flex items-center gap-2 px-3 py-1.5 rounded-full text-xs font-bold border"
          [class]="styles()"
          [attr.aria-live]="'polite'">
      <span class="w-2 h-2 rounded-full" [class]="dot()"></span>
      {{ label() }}
    </span>
  `
})
export class SyncChipComponent {
  private readonly queue = inject(SyncQueueService);

  label(): string {
    switch (this.queue.state()) {
      case 'SYNCED': return 'Synced';
      case 'LOCAL': return `Local only, ${this.queue.pendingCount()}`;
      case 'SYNCING': return `Syncing ${this.queue.pendingCount()}`;
      case 'FAILED': return `Failed ${this.queue.failedCount()}`;
    }
  }

  styles(): string {
    switch (this.queue.state()) {
      case 'SYNCED': return 'text-[#145C32] bg-[#E4F2E9] border-[#B9DEC8]';
      case 'LOCAL': return 'text-[#1F4A5C] bg-[#E7F0F4] border-[#C4D9E2]';
      case 'SYNCING': return 'text-[#8A4A12] bg-[#FBEEE1] border-[#EBD3B8]';
      case 'FAILED': return 'text-[#8E1D17] bg-[#FBE9E7] border-[#F0C5C0]';
    }
  }

  dot(): string {
    switch (this.queue.state()) {
      case 'SYNCED': return 'bg-verified';
      case 'LOCAL': return 'bg-[#1C5D99]';
      case 'SYNCING': return 'bg-caution';
      case 'FAILED': return 'bg-critical';
    }
  }
}
