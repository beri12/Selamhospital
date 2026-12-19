import { CommonModule } from '@angular/common';
import { Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { SyncChipComponent } from '../../shared/components/sync-chip.component';
import { LaboratoryService, WorklistRow } from './laboratory.service';

/**
 * The laboratory worklist.
 *
 * The barcode field holds focus, because a technician works with a scanner gun
 * in one hand and a tube in the other, and a lost focus means a scan that goes
 * nowhere.
 */
@Component({
  selector: 'selam-lab-worklist',
  standalone: true,
  imports: [CommonModule, FormsModule, SyncChipComponent],
  templateUrl: './worklist.component.html'
})
export class WorklistComponent {
  private readonly lab = inject(LaboratoryService);

  readonly stage = signal<'collect' | 'run' | 'verify' | 'released'>('verify');
  readonly rows = signal<WorklistRow[]>([]);
  readonly barcode = signal('');

  readonly lateCount = computed(() => this.rows().filter((r) => r.minutesSinceCollection > 60).length);

  ngOnInit(): void {
    this.load();
  }

  load(): void {
    this.lab.worklist(this.stage()).subscribe((rows) => this.rows.set(rows));
  }

  setStage(stage: 'collect' | 'run' | 'verify' | 'released'): void {
    this.stage.set(stage);
    this.load();
  }

  /** Called on Enter from the barcode field, which is what a scanner gun sends. */
  onScan(): void {
    const code = this.barcode().trim();
    if (!code) return;
    this.lab.collect(code).subscribe({
      next: () => {
        this.barcode.set('');
        this.load();
      },
      error: () => this.barcode.set('')
    });
  }

  ageTone(minutes: number): string {
    if (minutes > 60) return 'text-critical font-bold';
    if (minutes > 45) return 'text-caution font-bold';
    return 'text-slate';
  }

  rowTone(minutes: number): string {
    if (minutes > 60) return 'bg-[#FFF8F7]';
    if (minutes > 45) return 'bg-[#FFFCF8]';
    return 'bg-white';
  }
}
