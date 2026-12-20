/** The pharmacy service's shapes, as its API returns them. Quantities are decimals, sent and read as numbers. */

export type Priority = 'ROUTINE' | 'URGENT' | 'STAT';
export type ItemStatus = 'PENDING' | 'VERIFIED' | 'REJECTED' | 'PARTIALLY_DISPENSED' | 'DISPENSED';
export type PrescriptionStatus = 'NEW' | 'IN_PREPARATION' | 'PARTIALLY_DISPENSED' | 'DISPENSED' | 'CANCELLED';

export interface Medicine {
  id: string;
  code: string;
  genericName: string;
  brandName: string | null;
  strength: string;
  dosageForm: string;
  unitOfIssue: string;
  drugClass: string | null;
  controlled: boolean;
  active: boolean;
  version: number;
}

export interface MedicineRequest {
  code: string;
  genericName: string;
  brandName: string | null;
  strength: string;
  dosageForm: string;
  unitOfIssue: string;
  drugClass: string | null;
  controlled: boolean;
  active: boolean;
  version: number | null;
}

export interface StockLine {
  stockId: string;
  medicineId: string;
  medicineCode: string;
  medicineName: string;
  unitOfIssue: string;
  controlled: boolean;
  batchId: string;
  batchNumber: string;
  expiryDate: string;
  batchStatus: string;
  available: number;
  expired: boolean;
  expiringSoon: boolean;
}

export interface QueueEntry {
  id: string;
  encounterId: string;
  patientId: string;
  prescriberName: string | null;
  status: PrescriptionStatus;
  prescribedAt: string;
  priority: Priority;
  items: number;
  toVerify: number;
  toDispense: number;
  controlled: boolean;
}

export interface Allocation {
  stockId: string;
  batchId: string;
  batchNumber: string;
  expiry: string;
  quantity: number;
}

export interface PrescriptionItem {
  id: string;
  clinicalOrderId: string | null;
  medicineId: string | null;
  medicineCode: string;
  medicineName: string;
  dose: string;
  route: string | null;
  frequency: string;
  durationDays: number | null;
  quantity: number;
  dispensedQuantity: number;
  unitOfIssue: string | null;
  controlled: boolean;
  priority: Priority;
  instructions: string | null;
  safetyOverrideReason: string | null;
  status: ItemStatus;
  verifiedBy: string | null;
  verifiedByName: string | null;
  verifiedAt: string | null;
  rejectedReason: string | null;
  /** Usable stock here; only pharmacists are sent it. */
  onHand: number | null;
  plan: Allocation[] | null;
  /** Billing's word that it may be given out; null while the patient has still to pay. */
  payment: ItemPayment | null;
}

/**
 * PAID: the invoice holding it is paid. DEFERRED: a billing supervisor released it before payment, with the
 * reason as the note. BEFORE_GATE: verified before payment was required.
 */
export interface ItemPayment {
  basis: 'PAID' | 'DEFERRED' | 'BEFORE_GATE';
  invoiceNumber: string | null;
  clearedByName: string | null;
  clearedAt: string;
  note: string | null;
}

export interface Dispensing {
  id: string;
  dispensedByName: string | null;
  checkedByName: string | null;
  counselled: boolean;
  dispensedAt: string;
  lines: { itemId: string; medicineName: string; batchNumber: string; expiryDate: string; quantity: number }[];
}

export interface Prescription {
  id: string;
  encounterId: string;
  patientId: string;
  prescriberId: string;
  prescriberName: string | null;
  status: PrescriptionStatus;
  prescribedAt: string;
  items: PrescriptionItem[];
  dispensings: Dispensing[];
}

/** A medication order as the clinical service returns it. */
export interface MedicationOrder {
  id: string;
  orderType: string;
  itemCode: string;
  itemName: string;
  priority: Priority;
  status: string;
  orderedAt: string;
  warning: string | null;
  dose: string | null;
  route: string | null;
  frequency: string | null;
  durationDays: number | null;
  quantity: number | null;
  safetyOverrideReason: string | null;
}

export interface MedicationRequest {
  itemCode: string;
  itemName: string;
  dose: string;
  route: string | null;
  frequency: string;
  durationDays: number | null;
  quantity: number;
  priority: Priority;
  instructions: string | null;
  safetyOverrideReason: string | null;
}

export const ITEM_STATUS_TEXT: Record<ItemStatus, string> = {
  PENDING: 'Waiting for the pharmacist',
  VERIFIED: 'Verified, to dispense',
  REJECTED: 'Not dispensed',
  PARTIALLY_DISPENSED: 'Partly dispensed',
  DISPENSED: 'Dispensed'
};

export const PRESCRIPTION_STATUS_TEXT: Record<PrescriptionStatus, string> = {
  NEW: 'New',
  IN_PREPARATION: 'In preparation',
  PARTIALLY_DISPENSED: 'Partly dispensed',
  DISPENSED: 'Dispensed',
  CANCELLED: 'Cancelled'
};

export const ROUTES = ['ORAL', 'IV', 'IM', 'SC', 'TOPICAL', 'INHALED', 'RECTAL', 'SUBLINGUAL', 'OPHTHALMIC'];

/** "Amoxicillin 500 mg capsule". */
export function medicineName(m: Medicine): string {
  return `${m.genericName} ${m.strength} ${m.dosageForm.toLowerCase()}`;
}

/** "21 capsules", without trailing zeros. */
export function amount(quantity: number | null, unit: string | null): string {
  if (quantity === null || quantity === undefined) return '';
  const n = Number(quantity);
  const word = (unit ?? 'unit').toLowerCase().replace(/_/g, ' ');
  return `${n} ${n === 1 ? word : word + 's'}`;
}

export function remaining(i: PrescriptionItem): number {
  return Math.round((Number(i.quantity) - Number(i.dispensedQuantity)) * 1000) / 1000;
}
