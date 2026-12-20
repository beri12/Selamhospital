export type InvoiceStatus = 'OPEN' | 'ISSUED' | 'PART_PAID' | 'PAID' | 'VOID';
export type PaymentMethod = 'CASH' | 'BANK_TRANSFER' | 'TELEBIRR';

export interface InvoiceLine {
  id: string;
  serviceCode: string;
  description: string;
  sourceType: 'CLINICAL_ORDER' | 'PRESCRIPTION_ITEM' | 'DISPENSING' | 'MANUAL' | null;
  sourceId: string | null;
  quantity: number;
  unitPrice: number | null;
  lineTotal: number | null;
  currency: string | null;
  status: 'PRICED' | 'UNPRICED';
  serviceDate: string | null;
  addedByName: string | null;
  addedAt: string | null;
}

export interface PaymentSummary {
  id: string;
  receiptNumber: string;
  method: PaymentMethod;
  amount: number;
  currency: string;
  providerReference: string | null;
  takenByName: string | null;
  paidAt: string;
}

export interface Invoice {
  id: string;
  invoiceNumber: string | null;
  patientId: string;
  encounterId: string | null;
  status: InvoiceStatus;
  currency: string | null;
  total: number;
  paid: number;
  outstanding: number;
  unpricedLines: number;
  createdAt: string;
  issuedAt: string | null;
  issuedByName: string | null;
  lines: InvoiceLine[];
  payments: PaymentSummary[];
  /** Medicines released to the pharmacy before payment. What is owed does not change. */
  deferrals: Deferral[];
}

export interface Deferral {
  id: string;
  reason: string;
  charges: number;
  deferredByName: string;
  deferredAt: string;
}

export interface InvoiceSummary {
  id: string;
  invoiceNumber: string | null;
  patientId: string;
  encounterId: string | null;
  status: InvoiceStatus;
  currency: string | null;
  total: number;
  paid: number;
  outstanding: number;
  lines: number;
  unpricedLines: number;
  createdAt: string;
  issuedAt: string | null;
}

export interface PricedService {
  serviceCode: string;
  serviceName: string | null;
  unitPrice: number;
  currency: string;
  priceLevel: 'ORGANIZATION' | 'FACILITY';
}

export interface MethodTotal {
  method: PaymentMethod;
  payments: number;
  amount: number;
}

export interface Shift {
  id: string;
  counterName: string;
  openedBy: string;
  openedByName: string | null;
  openedAt: string;
  openingFloat: number;
  status: 'OPEN' | 'CLOSED';
  totals: MethodTotal[];
  cashTaken: number;
  expectedCash: number;
  countedCash: number | null;
  variance: number | null;
  varianceNote: string | null;
  closedByName: string | null;
  closedAt: string | null;
}

export interface PaymentRequest {
  method: PaymentMethod;
  amount: number;
  tendered: number | null;
  reference: string | null;
  idempotencyKey: string;
}

export interface Receipt {
  paymentId: string;
  receiptNumber: string;
  facilityName: string;
  facilityCode: string;
  invoiceId: string;
  invoiceNumber: string;
  patientId: string;
  method: PaymentMethod;
  amount: number;
  currency: string;
  tendered: number | null;
  changeGiven: number | null;
  reference: string | null;
  takenByName: string | null;
  counterName: string;
  paidAt: string;
  invoiceTotal: number;
  paidToDate: number;
  outstandingAfter: number;
  lines: InvoiceLine[];
}

export const INVOICE_STATUS_TEXT: Record<InvoiceStatus, string> = {
  OPEN: 'Charges being added',
  ISSUED: 'Issued, unpaid',
  PART_PAID: 'Part paid',
  PAID: 'Paid',
  VOID: 'Void'
};

export const METHOD_TEXT: Record<PaymentMethod, string> = {
  CASH: 'Cash',
  BANK_TRANSFER: 'Bank transfer',
  TELEBIRR: 'Telebirr'
};

/** 1234.5 → "1,234.50". Amounts arrive as numbers in the invoice's currency. */
export function money(value: number | null | undefined): string {
  if (value === null || value === undefined) return '';
  return Number(value).toLocaleString('en-US', { minimumFractionDigits: 2, maximumFractionDigits: 2 });
}

/** A fresh key for one payment attempt: sent again after a lost answer, it returns the first receipt. */
export function paymentKey(): string {
  return 'pay-' + crypto.randomUUID();
}
