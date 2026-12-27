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
      case 'SYNCED': return 'text-verified bg-success-soft border-success/30';
      case 'LOCAL': return 'text-brand-deep bg-brand-soft border-brand/25';
      case 'SYNCING': return 'text-caution bg-warning-soft border-warning/40';
      case 'FAILED': return 'text-critical bg-danger-soft border-danger/30';
    }
  }

  dot(): string {
    switch (this.queue.state()) {
      case 'SYNCED': return 'bg-verified';
      case 'LOCAL': return 'bg-brand';
      case 'SYNCING': return 'bg-caution';
      case 'FAILED': return 'bg-critical';
    }
  }
}
