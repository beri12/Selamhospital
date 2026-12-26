import { CommonModule } from '@angular/common';
import { ChangeDetectionStrategy, Component, computed, inject, OnInit, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Observable } from 'rxjs';
import { AuthService } from '../../core/auth/auth.service';
import { FacilityDirectory } from '../../core/organization/facility-directory.service';
import { Patient } from '../../shared/models/api.models';
import { PatientSummary, dayAndTime } from '../appointments/appointment.models';
import { AppointmentService, refusal } from '../appointments/appointment.service';
import { PatientService } from '../reception/patient.service';
import {
  INVOICE_STATUS_TEXT, METHOD_TEXT, Invoice, InvoiceSummary, PaymentMethod, PricedService, Receipt, Shift, money,
  paymentKey
} from './billing.models';
import { BillingService } from './billing.service';

type Tab = 'UNPAID' | 'OPEN' | 'PAID';

/**
 * The cashier's counter. Charges arrive from the laboratory and the pharmacy,
 * priced from approved tariffs; a charge without an approved price is shown
 * as such and holds the invoice back. The cashier issues the invoice, takes
 * payment during an open shift, prints the receipt, and at the end of the day
 * counts the drawer against what it should hold.
 */
@Component({
    changeDetection: ChangeDetectionStrategy.Eager,
    selector: 'selam-cashier',
    imports: [CommonModule, FormsModule],
    template: `
    <div class="flex flex-col gap-5">
      <div class="flex flex-wrap gap-4 items-end justify-between">
        <div>
          <h1 class="font-display text-3xl font-bold tracking-tight mb-1">Cashier</h1>
          <p class="text-sm text-mute">{{ rows().length }} {{ rows().length === 1 ? 'invoice' : 'invoices' }} {{ tabText[tab()] }}</p>
        </div>
      </div>

      @if (error()) {
        <p role="alert" class="text-sm text-critical bg-[#FBEAE9] border border-[#F0C9C6] rounded-field px-3 py-2">{{ error() }}</p>
      }

      @if (canCollect) {
        <section class="bg-white border border-line rounded-card p-4 flex flex-col gap-3" aria-label="Shift">
          @if (shift(); as s) {
            <div class="flex flex-wrap items-baseline gap-x-4 gap-y-1 text-sm">
              <span class="font-bold">{{ s.counterName }}</span>
              <span class="text-slate">Open since {{ when(s.openedAt) }}</span>
              <span>Float {{ money(s.openingFloat) }}</span>
              <span>Cash taken {{ money(s.cashTaken) }}</span>
              <span class="font-semibold">The drawer should hold {{ money(s.expectedCash) }}</span>
              @for (t of s.totals; track t.method) {
                <span class="text-slate">{{ methodText[t.method] }}: {{ t.payments }} · {{ money(t.amount) }}</span>
              }
            </div>
            <form class="flex flex-wrap items-end gap-2" (ngSubmit)="closeShift(s)">
              <label class="flex flex-col gap-1 text-xs font-semibold">Cash counted
                <input type="number" min="0" step="0.01" [(ngModel)]="counted" name="counted" required
                       class="min-h-[36px] w-36 px-2 border border-line rounded-field text-sm font-normal" />
              </label>
              @if (countedDiffers(s)) {
                <label class="flex flex-col gap-1 text-xs font-semibold grow">What explains the difference of {{ money(difference(s)) }}
                  <input [(ngModel)]="varianceNote" name="varianceNote" maxlength="500"
                         class="min-h-[36px] px-2 border border-line rounded-field text-sm font-normal" />
                </label>
              }
              <button type="submit" [disabled]="busy() || counted === null || (countedDiffers(s) && !varianceNote.trim())"
                      class="min-h-[36px] px-4 rounded-control border border-line text-sm font-bold disabled:opacity-50">Close shift</button>
            </form>
          } @else {
            @if (closedShift(); as c) {
              <p class="text-sm" role="status">
                {{ c.counterName }} closed. Counted {{ money(c.countedCash) }} against {{ money(c.expectedCash) }} expected{{ c.variance ? ', a difference of ' + money(c.variance) + ' (' + c.varianceNote + ')' : ', no difference' }}.
              </p>
            }
            <form class="flex flex-wrap items-end gap-2" (ngSubmit)="openShift()">
              <label class="flex flex-col gap-1 text-xs font-semibold">Counter
                <input [(ngModel)]="counterName" name="counterName" required maxlength="60"
                       class="min-h-[36px] w-40 px-2 border border-line rounded-field text-sm font-normal" />
              </label>
              <label class="flex flex-col gap-1 text-xs font-semibold">Opening float
                <input type="number" min="0" step="0.01" [(ngModel)]="openingFloat" name="openingFloat" required
                       class="min-h-[36px] w-36 px-2 border border-line rounded-field text-sm font-normal" />
              </label>
              <button type="submit" [disabled]="busy() || !counterName.trim() || openingFloat === null"
                      class="min-h-[36px] px-4 rounded-control bg-brand text-white text-sm font-bold disabled:opacity-50">Open shift</button>
              <span class="text-xs text-mute">Payments are taken during an open shift.</span>
            </form>
          }
        </section>
      }

      @if (receipt(); as r) {
        <section class="receipt bg-white border border-line rounded-card p-5 max-w-sm text-sm flex flex-col gap-2" aria-label="Receipt">
          <div class="text-center">
            <div class="font-bold text-base">{{ r.facilityName }}</div>
            <div class="text-xs">Receipt {{ r.receiptNumber }}</div>
            <div class="text-xs">{{ when(r.paidAt) }} · {{ r.counterName }}</div>
          </div>
          <div class="text-xs">Patient: {{ patientName(r.patientId) }} {{ patients().get(r.patientId)?.medicalRecordNumber ?? '' }}</div>
          <div class="text-xs">Invoice {{ r.invoiceNumber }}</div>
          <table class="w-full text-xs border-collapse">
            @for (l of r.lines; track l.id) {
              <tr><td class="py-0.5">{{ l.description }}{{ l.quantity !== 1 ? ' × ' + l.quantity : '' }}</td><td class="py-0.5 text-right tabular-nums">{{ money(l.lineTotal) }}</td></tr>
            }
            <tr class="border-t border-ink font-bold"><td class="py-1">Invoice total</td><td class="py-1 text-right tabular-nums">{{ money(r.invoiceTotal) }} {{ r.currency }}</td></tr>
            <tr><td>Paid now ({{ methodText[r.method] }})</td><td class="text-right tabular-nums">{{ money(r.amount) }}</td></tr>
            @if (r.tendered !== null) {
              <tr><td>Cash handed over</td><td class="text-right tabular-nums">{{ money(r.tendered) }}</td></tr>
              <tr><td>Change</td><td class="text-right tabular-nums">{{ money(r.changeGiven) }}</td></tr>
            }
            @if (r.reference) { <tr><td>Reference</td><td class="text-right">{{ r.reference }}</td></tr> }
            <tr><td>Paid to date</td><td class="text-right tabular-nums">{{ money(r.paidToDate) }}</td></tr>
            <tr class="font-bold"><td>Still owed</td><td class="text-right tabular-nums">{{ money(r.outstandingAfter) }}</td></tr>
          </table>
          <div class="text-xs">Received by {{ r.takenByName }}</div>
          <div class="flex gap-2 no-print">
            <button type="button" (click)="print()" class="min-h-[36px] px-4 rounded-control bg-brand text-white text-sm font-bold">Print receipt</button>
            <button type="button" (click)="receipt.set(null)" class="min-h-[36px] px-3 rounded-control border border-line text-sm font-bold">Close</button>
          </div>
        </section>
      }
      <div class="flex flex-wrap gap-2 items-center">
        <div class="flex flex-wrap gap-2" role="tablist" aria-label="Invoices">
          @for (t of tabs; track t.key) {
            <button type="button" role="tab" [attr.aria-selected]="tab() === t.key" (click)="setTab(t.key)"
                    class="min-h-[40px] px-3.5 rounded-field text-[12.5px] font-semibold border"
                    [class]="tab() === t.key ? 'bg-brand-soft text-brand-deep border-brand' : 'bg-white text-slate border-line'">{{ t.label }}</button>
          }
        </div>
        <form class="ml-auto flex gap-2" (ngSubmit)="search()" aria-label="Walk-in invoice">
          <input [(ngModel)]="term" name="term" placeholder="Patient name, phone or MRN" maxlength="80"
                 class="min-h-[40px] w-64 px-3 border border-line rounded-field text-sm" />
          <button type="submit" [disabled]="busy() || term.trim().length < 2"
                  class="min-h-[40px] px-3 rounded-control border border-line text-sm font-bold disabled:opacity-50">Find patient</button>
        </form>
      </div>

      @if (found().length) {
        <ul class="bg-white border border-line rounded-card divide-y divide-line" aria-label="Patients found">
          @for (p of found(); track p.id) {
            <li class="flex flex-wrap items-center gap-3 px-4 py-2 text-sm">
              <span class="font-semibold">{{ p.fullName }}</span>
              <span class="text-xs text-mute tabular-nums">{{ mrn(p) }}</span>
              <button type="button" (click)="startInvoice(p)" [disabled]="busy()"
                      class="ml-auto min-h-[32px] px-3 rounded-control bg-brand text-white text-xs font-bold disabled:opacity-50">Bill this patient</button>
            </li>
          }
        </ul>
      }

      <div class="flex flex-wrap gap-5 items-start">
        <div class="flex-[1_1_440px] min-w-0 bg-white border border-line rounded-card overflow-x-auto">
          <table class="w-full min-w-[520px] border-collapse text-sm">
            <thead>
              <tr class="bg-[#F7FAFB] text-left text-[11px] uppercase tracking-wider text-mute">
                <th scope="col" class="px-4 py-3 border-b border-line">Patient</th>
                <th scope="col" class="px-4 py-3 border-b border-line">Invoice</th>
                <th scope="col" class="px-4 py-3 border-b border-line text-right">Total</th>
                <th scope="col" class="px-4 py-3 border-b border-line text-right">Outstanding</th>
              </tr>
            </thead>
            <tbody>
              @for (row of rows(); track row.id) {
                <tr class="cursor-pointer" [class.bg-brand-soft]="selected()?.id === row.id" (click)="open(row.id)">
                  <td class="px-4 py-3 border-b border-[#EEF3F5]">
                    <button type="button" class="text-left font-semibold underline-offset-2 hover:underline" (click)="open(row.id); $event.stopPropagation()">
                      {{ patientName(row.patientId) }}
                    </button>
                    <div class="text-xs text-mute tabular-nums">{{ patients().get(row.patientId)?.medicalRecordNumber }}</div>
                  </td>
                  <td class="px-4 py-3 border-b border-[#EEF3F5]">
                    <div class="tabular-nums">{{ row.invoiceNumber ?? 'Not issued' }}</div>
                    <div class="text-xs text-mute">
                      {{ row.lines }} {{ row.lines === 1 ? 'charge' : 'charges' }} · {{ statusText[row.status] }}
                      @if (row.unpricedLines) { <span class="text-[#8A4B00] font-semibold">· {{ row.unpricedLines }} without a price</span> }
                    </div>
                  </td>
                  <td class="px-4 py-3 border-b border-[#EEF3F5] text-right tabular-nums">{{ money(row.total) }} <span class="text-xs text-mute">{{ row.currency }}</span></td>
                  <td class="px-4 py-3 border-b border-[#EEF3F5] text-right tabular-nums font-semibold">{{ money(row.outstanding) }}</td>
                </tr>
              } @empty {
                <tr><td colspan="4" class="px-5 py-12 text-center text-sm text-slate">{{ loading() ? 'Loading…' : emptyText[tab()] }}</td></tr>
              }
            </tbody>
          </table>
        </div>

        @if (selected(); as inv) {
          <section class="flex-[1_1_460px] min-w-0 bg-white border border-line rounded-card p-5 flex flex-col gap-4" aria-label="Invoice">
            <div class="flex flex-wrap items-baseline gap-x-3 gap-y-1">
              <h2 class="text-lg font-bold mr-auto">{{ patientName(inv.patientId) }}</h2>
              <span class="text-sm text-slate">{{ inv.invoiceNumber ?? 'Not issued yet' }} · {{ statusText[inv.status] }}</span>
            </div>
            @if (inv.issuedAt) { <p class="text-xs text-mute">Issued {{ when(inv.issuedAt) }}{{ inv.issuedByName ? ' by ' + inv.issuedByName : '' }}</p> }

            <table class="w-full text-sm border-collapse">
              <thead>
                <tr class="text-left text-[11px] uppercase tracking-wider text-mute">
                  <th scope="col" class="py-1">Charge</th>
                  <th scope="col" class="py-1 text-right">Qty</th>
                  <th scope="col" class="py-1 text-right">Price</th>
                  <th scope="col" class="py-1 text-right">Amount</th>
                </tr>
              </thead>
              <tbody>
                @for (l of inv.lines; track l.id) {
                  <tr class="border-t border-line align-top">
                    <td class="py-2">
                      <div>{{ l.description }}</div>
                      <div class="text-xs text-mute">{{ l.serviceCode }} · {{ sourceText(l.sourceType) }}{{ l.serviceDate ? ' · ' + l.serviceDate : '' }}</div>
                    </td>
                    <td class="py-2 text-right tabular-nums">{{ l.quantity }}</td>
                    @if (l.status === 'UNPRICED') {
                      <td colspan="2" class="py-2 text-right text-[#8A4B00] font-semibold">No approved price</td>
                    } @else {
                      <td class="py-2 text-right tabular-nums">{{ money(l.unitPrice) }}</td>
                      <td class="py-2 text-right tabular-nums">{{ money(l.lineTotal) }}</td>
                    }
                  </tr>
                } @empty {
                  <tr><td colspan="4" class="py-4 text-center text-slate">No charges yet.</td></tr>
                }
              </tbody>
              <tfoot>
                <tr class="border-t-2 border-ink font-bold"><td colspan="3" class="py-2">Total</td><td class="py-2 text-right tabular-nums">{{ money(inv.total) }} {{ inv.currency }}</td></tr>
                @if (inv.paid > 0) {
                  <tr><td colspan="3" class="py-1 text-slate">Paid</td><td class="py-1 text-right tabular-nums">{{ money(inv.paid) }}</td></tr>
                  <tr class="font-semibold"><td colspan="3" class="py-1">Outstanding</td><td class="py-1 text-right tabular-nums">{{ money(inv.outstanding) }}</td></tr>
                }
              </tfoot>
            </table>

            @if (inv.unpricedLines) {
              <p class="text-sm text-[#8A4B00]">
                {{ inv.unpricedLines === 1 ? 'One charge has' : inv.unpricedLines + ' charges have' }} no approved price, so the invoice cannot be issued.
                Ask for the price to be approved under Services and prices; issuing again picks it up.
              </p>
            }

            @if (inv.status === 'OPEN') {
              <form class="flex flex-wrap items-end gap-2 border-t border-line pt-3" (ngSubmit)="addCharge(inv)" aria-label="Add a charge">
                <label class="flex flex-col gap-1 text-xs font-semibold grow">Service
                  <select [(ngModel)]="chargeCode" name="chargeCode" class="min-h-[36px] px-2 border border-line rounded-field text-sm font-normal bg-white">
                    <option value="">Choose a priced service</option>
                    @for (s of services(); track s.serviceCode) {
                      <option [value]="s.serviceCode">{{ s.serviceName ?? s.serviceCode }} · {{ money(s.unitPrice) }} {{ s.currency }}</option>
                    }
                  </select>
                </label>
                <label class="flex flex-col gap-1 text-xs font-semibold">Quantity
                  <input type="number" min="0.001" step="any" [(ngModel)]="chargeQuantity" name="chargeQuantity"
                         class="min-h-[36px] w-24 px-2 border border-line rounded-field text-sm font-normal" />
                </label>
                <button type="submit" [disabled]="busy() || !chargeCode || !(chargeQuantity > 0)"
                        class="min-h-[36px] px-3 rounded-control border border-line text-sm font-bold disabled:opacity-50">Add charge</button>
              </form>
              <div class="flex justify-end">
                <button type="button" (click)="issue(inv)" [disabled]="busy() || inv.lines.length === 0"
                        class="min-h-[38px] px-4 rounded-control bg-brand text-white text-sm font-bold disabled:opacity-50">Issue invoice</button>
              </div>
            }

            @if (inv.deferrals.length) {
              <ul class="flex flex-col gap-1 text-sm text-[#8A4B00]" aria-label="Deferrals">
                @for (d of inv.deferrals; track d.id) {
                  <li>Medicines released before payment by {{ d.deferredByName }} {{ when(d.deferredAt) }}: {{ d.reason }}</li>
                }
              </ul>
            }

            @if (canDefer && inv.status !== 'PAID' && holdsMedicines(inv)) {
              <form class="flex flex-col gap-2 border-t border-line pt-3" (ngSubmit)="defer(inv)" aria-label="Defer payment">
                <label class="flex flex-col gap-1 text-xs font-semibold">Why must the medicines be given before payment?
                  <textarea [(ngModel)]="deferReason" name="deferReason" rows="2" maxlength="500"
                            class="px-3 py-2 border border-line rounded-field text-sm font-normal"></textarea>
                </label>
                <p class="text-xs text-slate">The pharmacy may then give out this invoice's medicines. What is owed does not change.</p>
                <div class="flex justify-end">
                  <button type="submit" [disabled]="busy() || deferReason.trim().length < 5"
                          class="min-h-[36px] px-3 rounded-control border border-line text-sm font-bold disabled:opacity-50">Defer payment</button>
                </div>
              </form>
            }

            @if (payable(inv) && canCollect) {
              @if (!shift()) {
                <p class="text-sm text-slate border-t border-line pt-3">Open your shift to take payment.</p>
              } @else {
                <form class="flex flex-col gap-3 border-t border-line pt-3" (ngSubmit)="pay(inv)" aria-label="Take payment">
                  <fieldset class="flex flex-wrap gap-2">
                    <legend class="sr-only">Payment method</legend>
                    @for (m of methods; track m) {
                      <label class="flex items-center gap-1.5 min-h-[36px] px-3 border rounded-field text-sm cursor-pointer"
                             [class]="method === m ? 'border-brand bg-brand-soft' : 'border-line'">
                        <input type="radio" name="method" [value]="m" [(ngModel)]="method" (ngModelChange)="newAttempt()" />
                        {{ methodText[m] }}
                      </label>
                    }
                  </fieldset>
                  <div class="flex flex-wrap items-end gap-2">
                    <label class="flex flex-col gap-1 text-xs font-semibold">Amount
                      <input type="number" min="0.01" step="0.01" [(ngModel)]="amount" name="amount" (ngModelChange)="newAttempt()"
                             class="min-h-[36px] w-36 px-2 border border-line rounded-field text-sm font-normal" />
                    </label>
                    @if (method === 'CASH') {
                      <label class="flex flex-col gap-1 text-xs font-semibold">Cash handed over
                        <input type="number" min="0" step="0.01" [(ngModel)]="tendered" name="tendered"
                               class="min-h-[36px] w-36 px-2 border border-line rounded-field text-sm font-normal" />
                      </label>
                      @if (change() !== null) {
                        <span class="min-h-[36px] flex items-center text-sm font-bold" aria-live="polite">Change {{ money(change()) }}</span>
                      }
                    }
                    @if (method === 'BANK_TRANSFER') {
                      <label class="flex flex-col gap-1 text-xs font-semibold grow">Bank reference
                        <input [(ngModel)]="reference" name="reference" maxlength="150"
                               class="min-h-[36px] px-2 border border-line rounded-field text-sm font-normal" />
                      </label>
                    }
                    <button type="submit" [disabled]="busy() || !canPay()"
                            class="ml-auto min-h-[38px] px-4 rounded-control bg-brand text-white text-sm font-bold disabled:opacity-50">Take payment</button>
                  </div>
                  @if (method === 'TELEBIRR') {
                    <p class="text-xs text-slate">Telebirr is not connected yet; the service will say so and nothing is charged.</p>
                  }
                </form>
              }
            }

            @if (inv.payments.length) {
              <div class="flex flex-col gap-1 border-t border-line pt-3">
                <h3 class="text-xs uppercase tracking-wider text-mute">Payments</h3>
                @for (p of inv.payments; track p.id) {
                  <div class="flex flex-wrap items-baseline gap-2 text-sm">
                    <span class="tabular-nums">{{ p.receiptNumber }}</span>
                    <span>{{ methodText[p.method] }} {{ money(p.amount) }}</span>
                    <span class="text-xs text-mute">{{ when(p.paidAt) }}{{ p.takenByName ? ' · ' + p.takenByName : '' }}{{ p.providerReference ? ' · ref ' + p.providerReference : '' }}</span>
                    <button type="button" class="ml-auto text-xs font-semibold underline" (click)="showReceipt(p.id)">Receipt</button>
                  </div>
                }
              </div>
            }
          </section>
        }
      </div>

    </div>
  `
})
export class CashierComponent implements OnInit {
  private readonly billing = inject(BillingService);
  private readonly appointments = inject(AppointmentService);
  private readonly patientSearch = inject(PatientService);
  private readonly auth = inject(AuthService);
  private readonly directory = inject(FacilityDirectory);

  readonly canCollect = this.auth.hasPermission('billing.collect');
  /** Supervisors may release medicines before payment. The service checks this too. */
  readonly canDefer = this.auth.hasPermission('billing.approve');
  readonly tabs: { key: Tab; label: string }[] = [
    { key: 'UNPAID', label: 'To pay' }, { key: 'OPEN', label: 'Not issued' }, { key: 'PAID', label: 'Paid' }
  ];
  readonly tabText: Record<Tab, string> = { UNPAID: 'waiting for payment', OPEN: 'with charges not yet issued', PAID: 'paid' };
  readonly emptyText: Record<Tab, string> = {
    UNPAID: 'Nothing is waiting for payment.', OPEN: 'No charges are waiting to be issued.', PAID: 'Nothing paid yet.'
  };
  readonly statusText = INVOICE_STATUS_TEXT;
  readonly methodText = METHOD_TEXT;
  readonly methods: PaymentMethod[] = ['CASH', 'BANK_TRANSFER', 'TELEBIRR'];
  readonly money = money;

  readonly tab = signal<Tab>('UNPAID');
  readonly rows = signal<InvoiceSummary[]>([]);
  readonly patients = signal<Map<string, PatientSummary>>(new Map());
  readonly selected = signal<Invoice | null>(null);
  readonly services = signal<PricedService[]>([]);
  readonly shift = signal<Shift | null>(null);
  readonly closedShift = signal<Shift | null>(null);
  readonly receipt = signal<Receipt | null>(null);
  readonly found = signal<Patient[]>([]);
  readonly busy = signal(false);
  readonly loading = signal(false);
  readonly error = signal<string | null>(null);
  private readonly zone = computed(() => {
    const id = this.auth.facilityId();
    return id ? this.directory.byId().get(id)?.timeZone : undefined;
  });

  counterName = 'Counter 1';
  openingFloat: number | null = 0;
  counted: number | null = null;
  varianceNote = '';
  term = '';
  chargeCode = '';
  chargeQuantity = 1;
  deferReason = '';
  method: PaymentMethod = 'CASH';
  amount: number | null = null;
  tendered: number | null = null;
  reference = '';
  /** One key per payment attempt; kept when the answer is lost, so sending again cannot take the money twice. */
  private key = paymentKey();

  ngOnInit(): void {
    this.load();
    if (this.canCollect) {
      this.billing.currentShift().subscribe({ next: (s) => this.shift.set(s), error: (e) => this.error.set(refusal(e)) });
    }
    this.billing.services().subscribe({ next: (s) => this.services.set(s), error: () => undefined });
  }

  setTab(tab: Tab): void {
    this.tab.set(tab);
    this.selected.set(null);
    this.load();
  }

  load(): void {
    this.loading.set(true);
    this.billing.invoices(this.tab()).subscribe({
      next: (rows) => { this.loading.set(false); this.rows.set(rows); this.lookUp(rows.map((r) => r.patientId)); },
      error: (e) => { this.loading.set(false); this.error.set(refusal(e)); }
    });
  }

  open(id: string): void {
    this.error.set(null);
    this.billing.invoice(id).subscribe({ next: (inv) => this.show(inv), error: (e) => this.error.set(refusal(e)) });
  }

  search(): void {
    this.error.set(null);
    this.patientSearch.search(this.term.trim(), 0, 10).subscribe({
      next: (page) => { this.found.set(page.items); if (!page.items.length) this.error.set('No patient matches that search.'); },
      error: (e) => this.error.set(refusal(e))
    });
  }

  /** The patient's walk-in invoice here, opened if there is none, for charges added at the counter. */
  startInvoice(p: Patient): void {
    this.patients.update((m) => new Map(m).set(p.id, { id: p.id, restricted: false, fullName: p.fullName, medicalRecordNumber: this.mrn(p) }));
    this.act(this.billing.openInvoice(p.id), () => { this.found.set([]); this.term = ''; this.tab.set('OPEN'); });
  }

  addCharge(inv: Invoice): void {
    this.act(this.billing.addCharge(inv.id, this.chargeCode, Number(this.chargeQuantity)), () => { this.chargeCode = ''; this.chargeQuantity = 1; });
  }

  defer(inv: Invoice): void {
    this.act(this.billing.defer(inv.id, this.deferReason.trim()), () => { this.deferReason = ''; });
  }

  holdsMedicines(inv: Invoice): boolean {
    return inv.lines.some((l) => l.sourceType === 'PRESCRIPTION_ITEM');
  }

  issue(inv: Invoice): void {
    this.act(this.billing.issue(inv.id), () => this.tab.set('UNPAID'));
  }

  pay(inv: Invoice): void {
    this.busy.set(true);
    this.error.set(null);
    this.billing.pay(inv.id, {
      method: this.method,
      amount: Number(this.amount),
      tendered: this.method === 'CASH' ? Number(this.tendered) : null,
      reference: this.method === 'BANK_TRANSFER' ? this.reference.trim() : null,
      idempotencyKey: this.key
    }).subscribe({
      next: (r) => {
        this.busy.set(false);
        this.key = paymentKey();
        this.tendered = null;
        this.reference = '';
        this.receipt.set(r);
        this.refreshShift();
        this.open(inv.id);
        this.load();
      },
      error: (e) => { this.busy.set(false); this.error.set(refusal(e)); }
    });
  }

  /** A changed method or amount is a different payment, so it gets a key of its own. */
  newAttempt(): void {
    this.key = paymentKey();
  }

  showReceipt(paymentId: string): void {
    this.billing.receipt(paymentId).subscribe({ next: (r) => this.receipt.set(r), error: (e) => this.error.set(refusal(e)) });
  }

  print(): void {
    document.body.classList.add('printing-receipt');
    window.print();
    document.body.classList.remove('printing-receipt');
  }

  openShift(): void {
    this.busy.set(true);
    this.error.set(null);
    this.billing.openShift(this.counterName.trim(), Number(this.openingFloat)).subscribe({
      next: (s) => { this.busy.set(false); this.shift.set(s); this.closedShift.set(null); },
      error: (e) => { this.busy.set(false); this.error.set(refusal(e)); }
    });
  }

  closeShift(s: Shift): void {
    this.busy.set(true);
    this.error.set(null);
    const note = this.varianceNote.trim();
    this.billing.closeShift(s.id, Number(this.counted), note || null).subscribe({
      next: (closed) => {
        this.busy.set(false);
        this.shift.set(null);
        this.closedShift.set(closed);
        this.counted = null;
        this.varianceNote = '';
      },
      error: (e) => { this.busy.set(false); this.error.set(refusal(e)); }
    });
  }

  difference(s: Shift): number {
    return Math.round((Number(this.counted) - s.expectedCash) * 100) / 100;
  }

  countedDiffers(s: Shift): boolean {
    return this.counted !== null && this.difference(s) !== 0;
  }

  change(): number | null {
    if (this.method !== 'CASH' || this.tendered === null || this.amount === null) return null;
    const c = Math.round((Number(this.tendered) - Number(this.amount)) * 100) / 100;
    return c >= 0 ? c : null;
  }

  canPay(): boolean {
    const amount = Number(this.amount);
    if (!(amount > 0)) return false;
    if (this.method === 'CASH') return this.tendered !== null && Number(this.tendered) >= amount;
    if (this.method === 'BANK_TRANSFER') return this.reference.trim().length > 0;
    return true;
  }

  payable(inv: Invoice): boolean {
    return inv.status === 'ISSUED' || inv.status === 'PART_PAID';
  }

  sourceText(source: string | null): string {
    return source === 'CLINICAL_ORDER' ? 'ordered' : source === 'PRESCRIPTION_ITEM' ? 'verified by the pharmacy'
      : source === 'DISPENSING' ? 'dispensed' : 'added at the counter';
  }

  mrn(p: Patient): string {
    return p.identifiers?.find((i) => i.type === 'MRN')?.value ?? '';
  }

  patientName(id: string): string {
    const p = this.patients().get(id);
    return p?.fullName ?? (p?.restricted ? 'Restricted record' : 'Patient');
  }

  when(instant: string | null): string {
    return instant ? dayAndTime(instant, this.zone()) : '';
  }

  private act(request: Observable<Invoice>, after?: () => void): void {
    this.busy.set(true);
    this.error.set(null);
    request.subscribe({
      next: (inv) => { this.busy.set(false); after?.(); this.show(inv); this.load(); },
      error: (e) => { this.busy.set(false); this.error.set(refusal(e)); }
    });
  }

  private show(inv: Invoice): void {
    if (this.selected()?.id !== inv.id) {
      this.method = 'CASH';
      this.tendered = null;
      this.reference = '';
      this.key = paymentKey();
    }
    this.amount = inv.outstanding > 0 ? inv.outstanding : null;
    this.selected.set(inv);
    this.lookUp([inv.patientId]);
  }

  private refreshShift(): void {
    this.billing.currentShift().subscribe({ next: (s) => this.shift.set(s), error: () => undefined });
  }

  private lookUp(ids: string[]): void {
    const missing = ids.filter((id) => !this.patients().has(id));
    if (!missing.length) return;
    this.appointments.patients(missing).subscribe({
      next: (found) => this.patients.update((m) => new Map([...m, ...found])),
      error: () => undefined
    });
  }
}
