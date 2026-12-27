import { CommonModule } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, computed, inject, OnInit, signal } from '@angular/core';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { Observable } from 'rxjs';
import { AuthService } from '../../core/auth/auth.service';
import { FacilityDirectory } from '../../core/organization/facility-directory.service';
import {
  BillableService, PAYER_CATEGORIES, SERVICE_CATEGORIES, Tariff, label
} from '../../core/organization/organization.models';
import { OrganizationService } from '../../core/organization/organization.service';

/**
 * Billable services and their prices. A price is drafted by one person and
 * takes effect only when another approves it; the screen offers approval only
 * to people who did not draft the tariff, and the server refuses it anyway.
 */
@Component({
    changeDetection: ChangeDetectionStrategy.Eager,
    selector: 'selam-catalogue',
    imports: [CommonModule, ReactiveFormsModule],
    template: `
    <div class="flex flex-col gap-6 max-w-6xl">
      <h1 class="font-display text-2xl font-bold">Services and prices</h1>

      @if (error()) {
        <p role="alert" class="text-sm text-critical bg-danger-soft border border-danger/30 rounded-field px-3 py-2">
          {{ error() }}
        </p>
      }

      @if (canApprove) {
        <section class="bg-white border border-line rounded-card p-6 flex flex-col gap-3">
          <h2 class="text-base font-bold">Awaiting approval</h2>
          @if (drafts().length === 0) {
            <p class="text-sm text-slate">No drafted prices are waiting.</p>
          }
          @for (t of drafts(); track t.id) {
            <div class="border border-line rounded-field p-3 flex flex-wrap items-center gap-3 text-sm">
              <span class="font-semibold">{{ serviceName(t.serviceId) }}</span>
              <span class="tabular-nums">{{ t.amount | number: '1.2-2' }} {{ t.currency }}</span>
              <span class="text-mute">{{ label(t.payerCategory) }} · {{ where(t) }} · from {{ t.effectiveFrom }}</span>
              <span class="text-mute">"{{ t.reason }}"</span>
              <div class="flex-1"></div>
              @if (t.createdBy === me) {
                <span class="text-xs text-caution">You drafted this. Someone else must approve it.</span>
              } @else {
                <input #note placeholder="Reason, if rejecting" aria-label="Reason for rejecting"
                       class="min-h-[34px] px-2 border border-line rounded-field text-xs" />
                <button type="button" (click)="reject(t, note.value)" [disabled]="busy()"
                        class="min-h-[34px] px-3 rounded-field border border-line text-xs font-semibold text-slate">
                  Reject
                </button>
                <button type="button" (click)="approve(t)" [disabled]="busy()"
                        class="min-h-[34px] px-3 rounded-field bg-brand text-white text-xs font-bold">
                  Approve
                </button>
              }
            </div>
          }
        </section>
      }

      <section class="bg-white border border-line rounded-card p-6 flex flex-col gap-4">
        <h2 class="text-base font-bold">Catalogue</h2>
        @if (services().length === 0) {
          <p class="text-sm text-slate">No services in the catalogue yet.</p>
        } @else {
          <table class="w-full text-sm border-collapse">
            <thead>
              <tr class="text-left text-xs text-mute border-b border-line">
                <th class="py-2 pr-3">Code</th><th class="py-2 pr-3">Name</th><th class="py-2 pr-3">Category</th>
                <th class="py-2 pr-3">Status</th><th class="py-2"></th>
              </tr>
            </thead>
            <tbody>
              @for (s of services(); track s.id) {
                <tr class="border-b border-line" [class.bg-brand-soft]="s.id === selectedId()">
                  <td class="py-2 pr-3 tabular-nums">{{ s.code }}</td>
                  <td class="py-2 pr-3 font-semibold">{{ s.name }}</td>
                  <td class="py-2 pr-3">{{ label(s.category) }}</td>
                  <td class="py-2 pr-3">{{ label(s.status) }}</td>
                  <td class="py-2 text-right">
                    <button type="button" (click)="select(s)"
                            class="min-h-[34px] px-3 rounded-field border border-line text-xs font-semibold">
                      Prices
                    </button>
                  </td>
                </tr>
              }
            </tbody>
          </table>
        }

        @if (canDraft) {
          <form [formGroup]="serviceForm" (ngSubmit)="createService()"
                class="grid grid-cols-1 md:grid-cols-4 gap-3 items-end border-t border-line pt-4">
            <input formControlName="code" placeholder="Code" aria-label="Service code"
                   class="min-h-[40px] px-3 border border-line rounded-field uppercase" />
            <input formControlName="name" placeholder="Name" aria-label="Service name"
                   class="min-h-[40px] px-3 border border-line rounded-field" />
            <select formControlName="category" aria-label="Category" class="min-h-[40px] px-2 border border-line rounded-field">
              @for (c of categories; track c) { <option [value]="c">{{ label(c) }}</option> }
            </select>
            <button type="submit" [disabled]="busy()"
                    class="min-h-[40px] px-4 rounded-control bg-brand text-white text-sm font-bold disabled:opacity-60">
              Add service
            </button>
          </form>
        }
      </section>

      @if (selected(); as service) {
        <section class="bg-white border border-line rounded-card p-6 flex flex-col gap-4">
          <h2 class="text-base font-bold">{{ service.name }}: prices</h2>
          @if (tariffs().length === 0) {
            <p class="text-sm text-slate">No prices yet. Billing cannot charge for this service until one is approved.</p>
          } @else {
            <table class="w-full text-sm border-collapse">
              <thead>
                <tr class="text-left text-xs text-mute border-b border-line">
                  <th class="py-2 pr-3">Amount</th><th class="py-2 pr-3">Payer</th><th class="py-2 pr-3">Where</th>
                  <th class="py-2 pr-3">From</th><th class="py-2 pr-3">To</th><th class="py-2 pr-3">Status</th>
                </tr>
              </thead>
              <tbody>
                @for (t of tariffs(); track t.id) {
                  <tr class="border-b border-line">
                    <td class="py-2 pr-3 tabular-nums font-semibold">{{ t.amount | number: '1.2-2' }} {{ t.currency }}</td>
                    <td class="py-2 pr-3">{{ label(t.payerCategory) }}</td>
                    <td class="py-2 pr-3">{{ where(t) }}</td>
                    <td class="py-2 pr-3 tabular-nums">{{ t.effectiveFrom }}</td>
                    <td class="py-2 pr-3 tabular-nums">{{ t.effectiveTo ?? 'open' }}</td>
                    <td class="py-2 pr-3">{{ label(t.status) }}{{ t.decisionNote ? ': ' + t.decisionNote : '' }}</td>
                  </tr>
                }
              </tbody>
            </table>
          }

          @if (canDraft) {
            @if (currency()) {
              <form [formGroup]="tariffForm" (ngSubmit)="draft(service)"
                    class="grid grid-cols-1 md:grid-cols-4 gap-3 items-end border-t border-line pt-4">
                <span class="md:col-span-4 text-sm font-semibold">Draft a price</span>
                <label class="flex flex-col gap-1.5">
                  <span class="text-xs font-semibold text-slate">Amount ({{ currency() }})</span>
                  <input formControlName="amount" inputmode="decimal" class="min-h-[40px] px-3 border border-line rounded-field tabular-nums" />
                </label>
                <label class="flex flex-col gap-1.5">
                  <span class="text-xs font-semibold text-slate">Payer</span>
                  <select formControlName="payerCategory" class="min-h-[40px] px-2 border border-line rounded-field">
                    @for (p of payers; track p) { <option [value]="p">{{ label(p) }}</option> }
                  </select>
                </label>
                <label class="flex flex-col gap-1.5">
                  <span class="text-xs font-semibold text-slate">Where</span>
                  <select formControlName="facilityId" class="min-h-[40px] px-2 border border-line rounded-field">
                    <option value="">Whole organisation</option>
                    @for (f of pricedFacilities(); track f.id) { <option [value]="f.id">{{ f.name }}</option> }
                  </select>
                </label>
                <label class="flex flex-col gap-1.5">
                  <span class="text-xs font-semibold text-slate">From</span>
                  <input formControlName="effectiveFrom" type="date" class="min-h-[40px] px-3 border border-line rounded-field" />
                </label>
                <label class="flex flex-col gap-1.5 md:col-span-3">
                  <span class="text-xs font-semibold text-slate">Reason</span>
                  <input formControlName="reason" class="min-h-[40px] px-3 border border-line rounded-field" />
                </label>
                <button type="submit" [disabled]="busy()"
                        class="min-h-[40px] px-4 rounded-control bg-brand text-white text-sm font-bold disabled:opacity-60">
                  Draft price
                </button>
              </form>
            } @else {
              <p class="text-sm text-slate">
                Prices are set in the organisation's currency. An organisation administrator must set up the profile first.
              </p>
            }
          }
        </section>
      }
    </div>
  `
})
export class CatalogueComponent implements OnInit {
  private readonly api = inject(OrganizationService);
  private readonly auth = inject(AuthService);
  private readonly directory = inject(FacilityDirectory);
  private readonly fb = inject(FormBuilder).nonNullable;

  readonly label = label;
  readonly categories = SERVICE_CATEGORIES;
  readonly payers = PAYER_CATEGORIES;
  readonly me = this.auth.currentUser()?.userId ?? '';
  readonly canDraft = this.auth.hasPermission('tariff.manage');
  readonly canApprove = this.auth.hasPermission('billing.approve');

  readonly busy = signal(false);
  readonly error = signal<string | null>(null);
  readonly services = signal<BillableService[]>([]);
  readonly drafts = signal<Tariff[]>([]);
  readonly tariffs = signal<Tariff[]>([]);
  readonly selectedId = signal<string | null>(null);
  readonly currency = signal<string | null>(null);

  readonly selected = computed(() => this.services().find((s) => s.id === this.selectedId()) ?? null);
  /** Facilities this user may price: their own, and branches under a hospital they cover. */
  readonly pricedFacilities = computed(() => {
    const user = this.auth.currentUser();
    const allowed = user?.allowedFacilities ?? [];
    const everywhere = this.auth.hasRole('ORG_ADMIN') || this.auth.hasRole('SUPER_ADMIN');
    return this.directory.facilities().filter((f) => f.status === 'ACTIVE'
      && (everywhere || allowed.includes(f.id) || (f.parentId !== null && allowed.includes(f.parentId))));
  });

  readonly serviceForm = this.fb.group({
    code: ['', Validators.required],
    name: ['', Validators.required],
    category: ['CONSULTATION', Validators.required]
  });

  readonly tariffForm = this.fb.group({
    amount: ['', Validators.required],
    payerCategory: ['CASH', Validators.required],
    facilityId: [''],
    effectiveFrom: [today(), Validators.required],
    reason: ['', Validators.required]
  });

  ngOnInit(): void {
    this.directory.refresh();
    this.loadServices();
    this.loadDrafts();
    this.api.profile().subscribe({
      next: (p) => this.currency.set(p.defaultCurrency),
      error: () => this.currency.set(null)
    });
  }

  serviceName(id: string): string {
    return this.services().find((s) => s.id === id)?.name ?? 'Service';
  }

  where(t: Tariff): string {
    return t.facilityId ? this.directory.nameOf(t.facilityId) ?? 'One facility' : 'Whole organisation';
  }

  select(s: BillableService): void {
    this.selectedId.set(s.id);
    this.loadTariffs(s.id);
  }

  createService(): void {
    const v = this.serviceForm.getRawValue();
    if (!v.code || !v.name) {
      this.error.set('A service needs a code and a name.');
      return;
    }
    this.run(this.api.createService({ code: v.code.toUpperCase(), name: v.name, category: v.category as BillableService['category'] }), () => {
      this.serviceForm.reset({ code: '', name: '', category: 'CONSULTATION' });
      this.loadServices();
    });
  }

  draft(service: BillableService): void {
    const v = this.tariffForm.getRawValue();
    const currency = this.currency();
    if (!currency || !v.amount || !v.reason || !v.effectiveFrom) {
      this.error.set('A price needs an amount, a start date and a reason.');
      return;
    }
    this.run(this.api.draftTariff({
      serviceId: service.id,
      facilityId: v.facilityId || null,
      payerCategory: v.payerCategory as Tariff['payerCategory'],
      amount: v.amount.trim(),
      currency,
      effectiveFrom: v.effectiveFrom,
      effectiveTo: null,
      reason: v.reason
    }), () => {
      this.tariffForm.patchValue({ amount: '', reason: '' });
      this.loadTariffs(service.id);
      this.loadDrafts();
    });
  }

  approve(t: Tariff): void {
    this.run(this.api.approveTariff(t.id), () => this.afterDecision(t));
  }

  reject(t: Tariff, note: string): void {
    if (!note.trim()) {
      this.error.set('Say why the price is rejected.');
      return;
    }
    this.run(this.api.rejectTariff(t.id, note.trim()), () => this.afterDecision(t));
  }

  private afterDecision(t: Tariff): void {
    this.loadDrafts();
    if (this.selectedId() === t.serviceId) this.loadTariffs(t.serviceId);
  }

  private loadServices(): void {
    this.api.services().subscribe({ next: (s) => this.services.set(s), error: (e) => this.fail(e) });
  }

  private loadDrafts(): void {
    if (!this.canApprove && !this.canDraft) return;
    this.api.tariffs({ status: 'DRAFT' }).subscribe({ next: (d) => this.drafts.set(d), error: (e) => this.fail(e) });
  }

  private loadTariffs(serviceId: string): void {
    this.api.tariffs({ serviceId }).subscribe({ next: (t) => this.tariffs.set(t), error: (e) => this.fail(e) });
  }

  private run<T>(call: Observable<T>, done: (value: T) => void): void {
    this.busy.set(true);
    this.error.set(null);
    call.subscribe({
      next: (value) => {
        this.busy.set(false);
        done(value);
      },
      error: (e: HttpErrorResponse) => {
        this.busy.set(false);
        this.fail(e);
      }
    });
  }

  private fail(e: HttpErrorResponse): void {
    const details = e.error?.error?.details as Array<{ field: string; message: string }> | undefined;
    const first = details && details.length > 0 ? ` (${details[0].field}: ${details[0].message})` : '';
    this.error.set((e.error?.error?.message ?? 'The change could not be saved.') + first);
  }
}

/** Today as yyyy-mm-dd in the workstation's own time zone. The server checks against the facility's. */
function today(): string {
  const d = new Date();
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`;
}
