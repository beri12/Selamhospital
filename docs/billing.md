# Billing and cashier

The billing service (port 8087, database `billing_db`) prices the work the
laboratory and the pharmacy do, gathers it on an invoice per visit, and takes
payment at the counter in a cashier's shift. In Angular, **Cashier** is the
counter (`/billing`); cashiers land there after signing in.

## Who does what

| Permission | Held by | Allows |
|---|---|---|
| `billing.invoice` | cashier, accountant | See invoices, open a walk-in invoice, add a charge, issue, read receipts |
| `billing.collect` | cashier | All of the above, plus open and close a shift and take payment |
| `billing.approve` | accountant | List the facility's shifts, read and close any shift |

The service checks every permission, limits invoices, payments and shifts to
the user's facility, and asks the patient service, as the user, whether they
may see the patient. Opening an invoice or adding a charge also refuses a
patient who is deceased, merged or inactive. A doctor or nurse gets 403.

## Prices

Billing does not keep prices of its own. It keeps a copy of the
organisation's **approved** tariffs from `selam.tariff` (`TariffApproved` v1,
`TariffClosed` v1). A tariff is drafted by one person and approved by another
in **Services and prices**; nothing reaches billing until it is approved.

- The price used is the **cash** tariff in force on the **local date of the
  service** at the facility. A facility's own tariff wins over the
  organisation's.
- **The service code billed is the lab test's or the medicine's code.** Give
  the catalogue service the same code (`CBC`, `AMOX500`) as the lab test and
  the formulary medicine.
- **A charge with no approved price is never given a guessed amount.** It
  waits on the invoice as *No approved price*, the invoice is not issued
  (`CHARGES_UNPRICED`, naming each charge), and issuing again prices it once
  the tariff is approved.
- Tariffs are in the organisation's currency (the organisation service refuses
  any other). A line priced in a different currency from its invoice is left
  unpriced, and issuing refuses it (`CURRENCY_MISMATCH`). No exchange rate is
  applied anywhere.
- Line totals are unit price × quantity, rounded to the cent.

## Charges

| Source | Event | Charged | Quantity |
|---|---|---|---|
| Laboratory test | `OrderPlaced` v2, `orderType` `LABORATORY`, on `selam.clinical` | when ordered | 1 |
| Medicine | `MedicationVerified` v1 on `selam.pharmacy` | when the pharmacist verifies the item | what remains to be given |
| Counter | `POST /invoices/{id}/charges` | when added | as entered |

- Medication orders are **not** charged when prescribed, nor when dispensed:
  they are charged once, per prescription item, when the pharmacist verifies
  it, so the patient can pay before the medicine is given (see "Payment before
  dispensing"). `MedicationDispensed` is no longer charged.
- A verified item the pharmacist then rejects (`PrescriptionItemRejected` v1)
  is taken off the invoice while it is still open. Once the invoice is issued
  its lines are frozen and the charge stays: removing it needs a credit note,
  which is not built. The service logs a warning instead.
- Items verified before this rule existed were marked `BEFORE_GATE` in the
  pharmacy and can still be dispensed; what remained of them is not charged.
- Imaging orders are not charged: no department performs them yet.
- **Each source is billed once.** A repeated event finds its line already
  there (unique on source type and source id) and is skipped.
- Events that cannot be read (an unknown version, an unreadable quantity, a
  negative price) go to `selam.dlq`.
- Charges go on the visit's **open** invoice, created by the first charge.
  Once an invoice is issued its lines are frozen (a database trigger refuses
  any change), and a later charge for the same visit opens a new invoice.
- A charge added at the counter must have an approved price today
  (`TARIFF_NOT_FOUND`). The service list offers only priced services.
- A patient with no visit gets a **walk-in** invoice: one open walk-in invoice
  per patient per facility (`POST /invoices` without `encounterId`). A visit
  already billed to another patient or branch is refused
  (`ENCOUNTER_ELSEWHERE`).

## Issuing

`POST /invoices/{id}/issue`. The invoice gets its number,
`{FACILITY}-INV-{year}-000001`, drawn in the same transaction, so issued
numbers run without gaps. An invoice with no charges is refused
(`INVOICE_EMPTY`). One that totals nothing is issued as paid. `InvoiceIssued`
v1 goes on `selam.billing` with identifiers, the total and the currency (no
service names or codes).

## Payments

`POST /invoices/{id}/payments` with `method`, `amount`, `tendered` (cash),
`reference` (bank transfer) and an `idempotencyKey`.

- **Only in the cashier's open shift** (`NO_OPEN_SHIFT`), against an issued
  invoice (`INVOICE_NOT_ISSUED`, `INVOICE_PAID`), in whole cents, never more
  than is outstanding (`OVERPAYMENT`; the database refuses it too).
- **Split payment**: several payments, by any mix of methods, until the
  invoice is paid. Status goes `ISSUED` → `PART_PAID` → `PAID`.
- **Cash** needs the cash handed over (`TENDERED_SHORT`); the change is
  recorded. **Bank transfer** needs the bank's reference
  (`REFERENCE_REQUIRED`).
- **Telebirr is not connected.** The adapter answers *unavailable*, the
  payment is refused (`PAYMENT_CHANNEL_UNAVAILABLE`) and nothing is recorded.
  Merchant onboarding, API access, signing keys and settlement rules have to
  be confirmed with the provider before a client is written. A provider that
  has not confirmed a payment is refused as `PAYMENT_PENDING`, never recorded
  as paid.
- **The idempotency key** is made by the counter once per attempt. Sent again
  (a lost answer, a double click), it returns the first receipt and takes no
  money. Sent with a different amount, method or invoice it is refused
  (`IDEMPOTENCY_KEY_REUSED`). The screen keeps the key when an answer is lost
  and makes a new one when the method or amount changes or a payment succeeds.
- Each payment gets a receipt, `{FACILITY}-RCT-{year}-000001`, and
  `PaymentReceived` v1 on `selam.billing`.
- **Payments are kept as taken**: a database trigger refuses any update or
  delete, and invoices cannot be deleted.

`GET /payments/{id}/receipt` gives the receipt: facility, counter, lines,
the amount, cash handed over and change, the reference, what had been paid by
then and what was still owed after it. **Print receipt** prints only the
receipt.

## Shifts

| | |
|---|---|
| `GET /shifts/current` | The signed-in cashier's open shift, with totals by method |
| `POST /shifts` | Open, with the counter's name and the opening float (`SHIFT_ALREADY_OPEN`) |
| `POST /shifts/{id}/close` | Close with the cash counted |
| `GET /shifts/{id}` | The shift and every payment in it |
| `GET /shifts` | The facility's recent shifts (`billing.approve`) |

The drawer should hold the opening float plus the cash taken. The variance is
counted minus expected. A drawer that does not balance is closed only with
the cashier's explanation (`VARIANCE_NOTE_REQUIRED`); the database enforces
both rules. Only the cashier who opened a shift, or a supervisor with
`billing.approve`, can read or close it. `CashierShiftClosed` v1 goes on
`selam.billing`.

## Payment before dispensing

Billing tells the pharmacy when its medicines may be given, with
`ChargesCleared` v1 on `selam.billing`: the invoice, organisation, facility,
patient, the basis, who cleared it and when, and the source of each charge. No
amounts and no patient details. The pharmacy reads only `PRESCRIPTION_ITEM`
charges and ignores another organisation's items.

- **PAID**: sent when an invoice becomes fully paid at the counter, or is
  issued at zero.
- **DEFERRED**: `POST /api/v1/billing/invoices/{id}/defer` with a reason (5 to
  500 characters), for a supervisor with `billing.approve`. This is the
  emergency release: the medicine is given now and the invoice stays owed, open
  or issued, at the same total. The deferral is kept (`payment_deferrals`,
  guarded like the ledger: never changed or deleted), audited
  (`PAYMENT_DEFER`), and shown on the invoice to the cashier. It is refused on
  a paid or cancelled invoice and on one with no medicine on it
  (`NOTHING_TO_RELEASE`). A cashier cannot defer.
- A later payment in full replaces a deferral in the pharmacy's record.

## Not built yet

- **Refunds, voids, discounts and waivers.** Each needs a maker-checker
  approval; none is offered, so no one can reduce what is owed at the counter.
- **Insurance and corporate payers.** Only cash tariffs are used.
- **Journal posting.** The accounting tables from V1 are not written to.
- **A consultation fee charged automatically.** Add it at the counter.
- **Payment before other services** (a lab test paid before collection).
  Only medicines wait for payment.
- **Credit notes**: a medicine rejected after its invoice was issued stays
  charged.
- **Telebirr and other mobile money**: see above.
- An order cancelled after it was charged is not uncharged, because the
  clinical service has no cancellation event yet.

## Tests

- `BillingRulesTest`: tariff choice, totals, statuses, change, expected cash,
  numbers.
- `BillingFlowIT` (HTTP, PostgreSQL): charge, issue, split payment with change;
  unpriced charges waiting; billed once and frozen lines; payment rules and
  idempotency; shift reconciliation; counter charges, facility prices and
  access; `ChargesCleared` on payment; deferral rules, its event and its
  guard.
- `ChargesIT` (Kafka): tariffs kept and closed, lab and verified-medicine
  charges billed once, a dispensing not charged, a rejected item withdrawn,
  bad events to the DLQ.
- Angular: `cashier.component.spec.ts` (4, with the deferral form).
- In a browser, against all nine services: a lab order and a dispensing
  billed, the unpriced lab test holding the invoice back until its price was
  approved, a consultation added at the counter, 300 in cash from 500 with
  200 change and a printed receipt, Telebirr refused, the rest by bank
  transfer, and the shift closed 5 short with the cashier's note.
