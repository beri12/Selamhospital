# Pharmacy

The pharmacy service (port 8086, database `pharmacy_db`) keeps the
organisation's formulary, each facility's stock by batch, the prescriptions
that arrive from consultations, and what was given from which batch. In
Angular, **Pharmacy** is the dispensing counter, **Pharmacy stock** is the
store, **Formulary** is the medicine list, and the consultation has a
**Prescriptions** panel.

## Who does what

| Permission | Held by | Allows |
|---|---|---|
| `formulary.manage` | pharmacist, super admin | List and change medicines |
| `stock.manage` | pharmacist, inventory officer | Receive stock, correct counts, recall batches |
| `pharmacy.dispense` | pharmacist | See the queue, verify, reject and dispense |
| `prescription.write` and `order.place` | doctor | Prescribe from a consultation |

Doctors and nurses (`encounter.document`) can read the formulary and the
consultation's prescription, without stock detail. The service checks every
permission, limits stock and prescriptions to the user's facility, and asks
the patient service, as the user, whether they may see the patient. Verifying
and dispensing also refuse a patient who is deceased, merged or inactive.

## The formulary

`GET/POST/PUT /api/v1/pharmacy/medicines`. One list for the organisation. A
medicine has a code (what prescriptions name), a generic name, an optional
brand, a strength, a form, the unit it is given in, a drug class, and whether
it is controlled.

- **No medicines are shipped.** Each organisation lists its own.
- **The drug class is what the allergy check matches.** A patient allergic to
  `PENICILLIN` is checked against every medicine whose class is `PENICILLIN`,
  whatever its name.
- **A medicine keeps its code** (`MEDICINE_CODE_FIXED`); one no longer used is
  set inactive and cannot be prescribed or received.
- **Versioned**: a change from an older version is refused (`MEDICINE_CHANGED`).
- Every change goes out as `MedicineChanged` v1 on `selam.medicine`
  (compacted). The clinical service keeps a copy of it.

## Stock

Each facility has one dispensing point for now; stock is held by batch.

- **Receive** `POST /api/v1/pharmacy/stock/receipts`: medicine, batch number,
  expiry date, quantity, and optionally the unit cost. A batch that has
  already expired, by the facility's local date, is refused
  (`BATCH_EXPIRED`). A batch number already known must have the same expiry
  (`BATCH_EXPIRY_MISMATCH`). A recalled batch cannot be received again
  (`BATCH_NOT_ACTIVE`).
- **Correct** `POST /api/v1/pharmacy/stock/{id}/adjustments`: a signed change
  with a reason. A count never goes below zero (`STOCK_BELOW_ZERO`).
- **Recall** `POST /api/v1/pharmacy/batches/{id}/recall`, with a reason. It
  applies to the batch everywhere and is not undone. Recalled units stay on
  the list until a correction removes them, and are never dispensed.
- **Levels** `GET /api/v1/pharmacy/stock`: each batch in stock, marked
  expired, or expiring within 90 days.

Every change is a line in the stock ledger (`stock_movements`). A controlled
medicine also gets a line in the controlled register, with the facility's
balance before and after. The database refuses any change to or removal of
either, and of dispensing records.

Prices are not kept here. What a patient is charged will come from the
organisation's approved tariffs, through billing.

## Prescriptions

A prescription is made when the first medication order of a consultation
arrives from the clinical service's `OrderPlaced` event (v2, `MEDICATION`).
Each order is one item: medicine, dose, route, frequency, days, quantity,
priority, the doctor's note, and any reason the doctor gave for overriding the
allergy check. An event delivered twice files one item. An order for a code
the formulary does not list, or no longer lists, is filed as **rejected** with
the reason, so it is not lost.

The prescription's state follows its items: new, in preparation (an item is
verified), partly dispensed, dispensed, or cancelled (every item rejected).

- **Queue** `GET /api/v1/pharmacy/prescriptions?open=true`: waiting
  prescriptions, most urgent first, then oldest. `open=false` lists the latest
  finished ones.
- **Verify** `POST .../{id}/items/{itemId}/verify`: the pharmacist has
  checked the item. Only a pending item, for a medicine still listed. This
  is what bills the medicine (`MedicationVerified`, below).
- **Reject** `POST .../{id}/items/{itemId}/reject`, with a reason the doctor
  sees. Only an item nothing has been given from, and not one already paid
  for (`ITEM_PAID`: refunds are not built).
- **Dispense** `POST .../{id}/dispense`: lines of item and quantity, and
  whether the patient was counselled. Each line is at most what remains of
  the item (`QUANTITY_EXCEEDS_PRESCRIBED`); a part can be given now and the
  rest later.
- **By consultation** `GET .../by-encounter/{encounterId}`: what the doctor
  and nurse see.

### Payment before dispensing

A verified item is not given until billing clears it (`PAYMENT_REQUIRED`
otherwise), and the database refuses any dispensed quantity on an item with no
payment basis. Billing clears it with `ChargesCleared` on `selam.billing`
(`docs/billing.md`): **PAID** when the invoice is paid in full, or
**DEFERRED** when a billing supervisor releases it with a reason, which the
counter shows. The item records the basis, invoice number, who cleared it,
when, and the deferral reason. Items verified before this rule were marked
`BEFORE_GATE` and can be dispensed as before. The counter shows "Waiting for
payment" with a **Check again** button instead of the Dispense control.

### First expiring, first out

The service, not the pharmacist, picks the batches: the one that expires
first, then the next. Expired (on or before today, at the facility), recalled
and reserved stock is never used. The counter shows the batches before
dispensing. If usable stock is short, nothing is given (`INSUFFICIENT_STOCK`)
and the counter offers what there is. Stock rows are locked while a dispense
runs, so two counters cannot give out the same units.

### Controlled medicines

A controlled medicine is dispensed by a pharmacist other than the one who
verified it (`SECOND_PHARMACIST_REQUIRED`); the verifier is recorded as the
checker on the dispensing record and as the witness in the controlled
register. The database refuses a dispensing record whose checker is its
dispenser, and a register line for a dispense without a different witness.
Controlled items verified by different pharmacists are dispensed separately
(`MIXED_CHECKERS`).

### Events

On `selam.pharmacy`, keyed by prescription, with no prices and no patient
details:

- `MedicationVerified` v1: the prescription, item, consultation, patient,
  organisation, facility, medicine code and name, the quantity remaining, and
  who verified it and when. Billing charges it (`docs/billing.md`).
- `PrescriptionItemRejected` v1, for an item rejected after verification, so
  billing can withdraw the charge.
- `MedicationDispensed` v1: the dispensing, prescription, consultation,
  patient, organisation and facility, and per line the clinical order,
  medicine code, medicine name and quantity. The consultation shows it; it is
  not charged.

## Checked

- `PharmacyRulesTest`: first expiring first, splitting across batches, expired
  and recalled batches skipped, reserved units held back, prescription state.
- `PharmacyFlowIT` (HTTP, PostgreSQL): formulary rules and events; receipts,
  expiry, corrections and the ledger guard; verify then dispense across two
  batches; controlled medicine with a second pharmacist and the register;
  short, expired and recalled stock; rejection; patient checks; isolation
  between branches and roles; dispensing refused until paid, by the service
  and by the database; rejection after charging refused; a deferral, then
  payment, and another organisation's clearance ignored.
- `PrescriptionsIT` (Kafka): medication orders become items, other orders are
  skipped, duplicates are ignored, an old version and an unreadable quantity
  go to `selam.dlq`; a `ChargesCleared` event clears an item.
- Angular specs for the counter and the prescriptions panel.
- In the browser, against every service: a pharmacist lists two medicines; the
  inventory officer's expired box is refused and three batches are received;
  the doctor prescribes both; the pharmacist verifies, sees the batch
  expiring first chosen, and dispenses; the controlled medicine waits for the
  second pharmacist, who dispenses it with the first named as checker; the
  doctor sees both given; stock went down from the right batch. That check
  was made before the payment gate; workflow 3 in `docs/e2e-tests.md` now
  covers verify, pay or defer, then dispense, in the browser.

## Not done yet

- Allergy recording, so the prescribing check has data to use.
- Returns to stock, transfers between stores, ward stock and inpatient
  medication administration.
- Stock reservations when an item is verified (the column exists; nothing
  sets it).
- Reorder levels and a purchasing workflow.
- Label printing.
