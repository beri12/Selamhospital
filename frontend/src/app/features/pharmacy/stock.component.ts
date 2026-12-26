import { CommonModule } from '@angular/common';
import { ChangeDetectionStrategy, Component, inject, OnInit, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { Observable } from 'rxjs';
import { AuthService } from '../../core/auth/auth.service';
import { refusal } from '../appointments/appointment.service';
import { Medicine, StockLine, medicineName } from './pharmacy.models';
import { PharmacyService } from './pharmacy.service';

/**
 * Stock at this facility's pharmacy, by batch, soonest expiry first within each
 * medicine. Deliveries are received by batch and expiry; a count is corrected
 * with a reason; a batch is recalled, and is never given out again. Every
 * change is kept in the stock ledger, and controlled medicines in the
 * controlled register.
 */
@Component({
    changeDetection: ChangeDetectionStrategy.Eager,
    selector: 'selam-pharmacy-stock',
    imports: [CommonModule, FormsModule, RouterLink],
    template: `
    <div class="flex flex-col gap-5">
      <div class="flex flex-wrap gap-4 items-end justify-between">
        <div>
          <h1 class="font-display text-3xl font-bold tracking-tight mb-1">Pharmacy stock</h1>
          <p class="text-sm text-mute">{{ lines().length }} {{ lines().length === 1 ? 'batch' : 'batches' }} in stock · {{ soon() }} expiring within 90 days</p>
        </div>
        <a routerLink="/pharmacy" class="text-sm font-semibold underline">Dispensing</a>
      </div>

      @if (error()) {
        <p role="alert" class="text-sm text-critical bg-[#FBEAE9] border border-[#F0C9C6] rounded-field px-3 py-2">{{ error() }}</p>
      }
      @if (notice()) { <p role="status" class="text-sm text-brand-deep">{{ notice() }}</p> }

      @if (canManage) {
        <form (ngSubmit)="receive()" class="bg-white border border-line rounded-card p-4 flex flex-wrap items-end gap-3" aria-label="Receive stock">
          <label class="flex flex-col gap-1 grow min-w-[220px]">
            <span class="text-xs text-slate">Medicine</span>
            <select [(ngModel)]="medicineId" name="medicine" class="min-h-[36px] px-2 border border-line rounded-field text-sm bg-white">
              <option [ngValue]="null">Choose a medicine</option>
              @for (m of medicines(); track m.id) { <option [ngValue]="m.id">{{ name(m) }}</option> }
            </select>
          </label>
          <label class="flex flex-col gap-1">
            <span class="text-xs text-slate">Batch number</span>
            <input [(ngModel)]="batchNumber" name="batchNumber" maxlength="100" class="min-h-[36px] w-36 px-3 border border-line rounded-field text-sm font-mono" />
          </label>
          <label class="flex flex-col gap-1">
            <span class="text-xs text-slate">Expiry date</span>
            <input type="date" [(ngModel)]="expiryDate" name="expiryDate" class="min-h-[36px] px-3 border border-line rounded-field text-sm" />
          </label>
          <label class="flex flex-col gap-1">
            <span class="text-xs text-slate">Quantity</span>
            <input type="number" min="0" step="any" [(ngModel)]="quantity" name="quantity" class="min-h-[36px] w-24 px-3 border border-line rounded-field text-sm" />
          </label>
          <label class="flex flex-col gap-1">
            <span class="text-xs text-slate">Unit cost (optional)</span>
            <input type="number" min="0" step="any" [(ngModel)]="unitCost" name="unitCost" class="min-h-[36px] w-28 px-3 border border-line rounded-field text-sm" />
          </label>
          <button type="submit" [disabled]="busy() || !medicineId || !batchNumber.trim() || !expiryDate || !quantity"
                  class="min-h-[36px] px-4 rounded-control bg-brand text-white text-sm font-bold disabled:opacity-50">Receive</button>
        </form>
      }

      <div class="bg-white border border-line rounded-card overflow-x-auto">
        <table class="w-full min-w-[720px] border-collapse text-sm">
          <thead>
            <tr class="bg-[#F7FAFB] text-left text-[11px] uppercase tracking-wider text-mute">
              <th scope="col" class="px-4 py-3 border-b border-line">Medicine</th>
              <th scope="col" class="px-4 py-3 border-b border-line">Batch</th>
              <th scope="col" class="px-4 py-3 border-b border-line">Expiry</th>
              <th scope="col" class="px-4 py-3 border-b border-line text-right">In stock</th>
              @if (canManage) { <th scope="col" class="px-4 py-3 border-b border-line"><span class="sr-only">Actions</span></th> }
            </tr>
          </thead>
          <tbody>
            @for (l of lines(); track l.stockId) {
              <tr [attr.aria-label]="l.medicineName + ' ' + l.batchNumber">
                <td class="px-4 py-3 border-b border-[#EEF3F5]">
                  {{ l.medicineName }} @if (l.controlled) { <span class="text-xs font-bold">Controlled</span> }
                </td>
                <td class="px-4 py-3 border-b border-[#EEF3F5] font-mono">{{ l.batchNumber }}
                  @if (l.batchStatus !== 'ACTIVE') { <span class="ml-1 text-xs font-bold text-critical font-sans">{{ l.batchStatus }}</span> }
                </td>
                <td class="px-4 py-3 border-b border-[#EEF3F5] tabular-nums">{{ l.expiryDate }}
                  @if (l.expired) { <span class="ml-1 text-xs font-bold text-critical">Expired</span> }
                  @else if (l.expiringSoon) { <span class="ml-1 text-xs font-bold text-[#8A4B00]">Expires soon</span> }
                </td>
                <td class="px-4 py-3 border-b border-[#EEF3F5] text-right tabular-nums font-semibold">{{ l.available }} <span class="text-xs text-mute font-normal">{{ l.unitOfIssue.toLowerCase() }}</span></td>
                @if (canManage) {
                  <td class="px-4 py-3 border-b border-[#EEF3F5] text-right">
                    <button type="button" (click)="editing.set(editing() === l.stockId ? null : l.stockId)" class="text-xs font-semibold underline">Correct or recall</button>
                  </td>
                }
              </tr>
              @if (editing() === l.stockId) {
                <tr>
                  <td [attr.colspan]="canManage ? 5 : 4" class="px-4 py-3 border-b border-line bg-[#F7FAFB]">
                    <div class="flex flex-wrap items-end gap-3">
                      <label class="flex flex-col gap-1">
                        <span class="text-xs text-slate">Add (+) or remove (−)</span>
                        <input type="number" step="any" [(ngModel)]="change" name="change" class="min-h-[34px] w-28 px-3 border border-line rounded-field text-sm bg-white" />
                      </label>
                      <label class="flex flex-col gap-1 grow">
                        <span class="text-xs text-slate">Reason</span>
                        <input [(ngModel)]="reason" name="reason" maxlength="255" class="min-h-[34px] px-3 border border-line rounded-field text-sm bg-white" />
                      </label>
                      <button type="button" (click)="adjust(l)" [disabled]="busy() || !change || !reason.trim()"
                              class="min-h-[34px] px-3 rounded-control border border-line text-xs font-bold disabled:opacity-50">Correct count</button>
                      @if (l.batchStatus !== 'RECALLED') {
                        <button type="button" (click)="recall(l)" [disabled]="busy() || !reason.trim()"
                                class="min-h-[34px] px-3 rounded-control border border-critical text-critical text-xs font-bold disabled:opacity-50">Recall batch</button>
                      }
                    </div>
                    <p class="text-xs text-mute mt-2">A recall applies to the batch at every branch and is not undone. Remove the recalled units with a correction once they leave the shelf.</p>
                  </td>
                </tr>
              }
            } @empty {
              <tr><td colspan="5" class="px-5 py-12 text-center text-sm text-slate">{{ loading() ? 'Loading…' : 'Nothing in stock at this facility.' }}</td></tr>
            }
          </tbody>
        </table>
      </div>
    </div>
  `
})
export class StockComponent implements OnInit {
  private readonly pharmacy = inject(PharmacyService);
  private readonly auth = inject(AuthService);

  readonly canManage = this.auth.hasPermission('stock.manage');
  readonly lines = signal<StockLine[]>([]);
  readonly medicines = signal<Medicine[]>([]);
  readonly editing = signal<string | null>(null);
  readonly busy = signal(false);
  readonly loading = signal(false);
  readonly error = signal<string | null>(null);
  readonly notice = signal<string | null>(null);

  medicineId: string | null = null;
  batchNumber = '';
  expiryDate = '';
  quantity: number | null = null;
  unitCost: number | null = null;
  change: number | null = null;
  reason = '';

  ngOnInit(): void {
    this.load();
    if (this.canManage) {
      this.pharmacy.medicines(true).subscribe({ next: (m) => this.medicines.set(m), error: (e) => this.error.set(refusal(e)) });
    }
  }

  soon(): number {
    return this.lines().filter((l) => l.expiringSoon || l.expired).length;
  }

  name(m: Medicine): string {
    return medicineName(m);
  }

  load(): void {
    this.loading.set(true);
    this.pharmacy.stock().subscribe({
      next: (l) => { this.loading.set(false); this.lines.set(l); },
      error: (e) => { this.loading.set(false); this.error.set(refusal(e)); }
    });
  }

  receive(): void {
    this.run(this.pharmacy.receive(this.medicineId!, this.batchNumber.trim(), this.expiryDate, Number(this.quantity),
      this.unitCost === null || this.unitCost === undefined ? null : Number(this.unitCost)), (l) => {
      this.notice.set(`Received. ${l.medicineName}, batch ${l.batchNumber}: ${l.available} in stock.`);
      this.batchNumber = '';
      this.expiryDate = '';
      this.quantity = null;
      this.unitCost = null;
    });
  }

  adjust(l: StockLine): void {
    this.run(this.pharmacy.adjust(l.stockId, Number(this.change), this.reason.trim()), () => {
      this.notice.set(`Corrected ${l.medicineName}, batch ${l.batchNumber}.`);
    });
  }

  recall(l: StockLine): void {
    this.run(this.pharmacy.recall(l.batchId, this.reason.trim()), () => {
      this.notice.set(`Batch ${l.batchNumber} recalled. It will not be dispensed.`);
    });
  }

  private run<T>(request: Observable<T>, done: (value: T) => void): void {
    this.busy.set(true);
    this.error.set(null);
    this.notice.set(null);
    request.subscribe({
      next: (v) => {
        this.busy.set(false);
        this.editing.set(null);
        this.change = null;
        this.reason = '';
        done(v);
        this.load();
      },
      error: (e) => { this.busy.set(false); this.error.set(refusal(e)); }
    });
  }
}
