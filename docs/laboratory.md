# Laboratory

The laboratory service (port 8085, database `laboratory_db`) keeps the
laboratory's test catalogue and the work on each order: the specimen, its
barcode, the results, their verification and release, and the doctor's
review. In Angular, the **Laboratory** screen is the worklist, **Tests and
ranges** is the catalogue, and the consultation has a **Laboratory** panel.

## Who does what

| Permission | Held by | Allows |
|---|---|---|
| `lab.catalogue.manage` | pathologist, super admin | Add and change tests, analytes and ranges |
| `lab.collect` | nurse, laboratory technician, pathologist | Collect a specimen and print its barcode |
| `lab.process` | laboratory technician, pathologist | Receive specimens, reject them, enter results |
| `lab.verify` | pathologist | Verify and release results |
| `order.place` | doctor | Order tests, record having seen the results |

The worklist shows each user only the steps they may do. The service checks
every permission again, and limits every order to the user's facility.

## The catalogue

`GET/POST/PUT /api/v1/lab/tests`. A test has a code, a name, a specimen type,
a department, a turnaround time, and the things it measures (analytes). An
analyte is either a number, with a unit and a number of decimal places, or
words. A numeric analyte can have reference and critical ranges by sex and by
age in whole years: "from", and "under" (not including).

- **No ranges are shipped.** Each laboratory enters its own, from its
  analysers and its sign-off. With no range that fits the patient, a result is
  stored without a flag, and the screen says there is no range for them.
- **Checked when saved.** Two ranges for the same sex whose ages overlap are
  refused (`RANGES_OVERLAP`): the choice would be ambiguous. Limits must rise
  from critical low to low to high to critical high (`RANGE_ORDER`). A text
  analyte cannot have ranges.
- **A test keeps its code**, because orders refer to it (`LAB_TEST_CODE_FIXED`).
  A test no longer offered is set inactive.
- **Versioned.** A change names the version it was made from; a change from an
  older version is refused with `LAB_TEST_CHANGED`.
- Every change goes out as `LabTestChanged` on the compacted topic
  `selam.lab-test`, which the clinical service uses to check orders.

## From order to release

1. **Ordered.** The doctor orders from the consultation. The clinical service
   publishes `OrderPlaced`; the laboratory makes one order from each
   laboratory `OrderPlaced` (version 2), once even if the event arrives
   twice. A code the laboratory does not have, or a test not offered, makes
   an order marked **refused**, with the reason, which the doctor sees.
2. **Collected.** `POST /api/v1/lab/orders/{id}/collect`. A barcode is issued:
   the facility code, the date in the facility's time zone, a four-digit number
   for the day from a counter in the database, and a check digit, such as
   `BOLE2701040001` followed by its check digit. Barcodes are unique per facility.
3. **Received.** `POST /api/v1/lab/specimens/receive` with the scanned barcode.
   A number keyed in wrongly is caught by its check digit (`BARCODE_MISTYPED`)
   rather than taken for another specimen. A specimen that cannot be used is
   rejected with a reason (`/reject-specimen`); the order goes back to be
   collected again, with a new barcode.
4. **Results entered.** `POST /api/v1/lab/orders/{id}/results`, with a value
   for every analyte, to its number of decimal places. Each numeric value is
   flagged against the range for the patient's sex and age, taken from the
   patient service as the signed-in user: normal, low, high, critically low,
   critically high. The range used is stored with the result. A correction
   before verification names the entry it replaces (`replacesEntryId`), so
   two people entering at once cannot overwrite each other
   (`RESULTS_CHANGED`).
5. **Critical values.** Before a critical value is released, someone records
   who was telephoned and confirms they read the values back
   (`/critical-call`). A critical value is verified by someone other than the
   person who entered it (`SECOND_PERSON_REQUIRED`). The database refuses
   both as well. Other results may be verified by whoever entered them.
6. **Verified and released.** `POST /api/v1/lab/orders/{id}/verify`. The
   results become visible to doctors, and `LabResultReleased` goes out on
   `selam.laboratory`, with identifiers, whether it is an amendment, and
   whether it has a critical value. No values are in the event.
7. **Reviewed.** The doctor records having seen the results
   (`/review`). The time and name are kept.

## Amendments

A released result is changed by entering new results with a reason
(`AMENDMENT_REASON_REQUIRED` without one). Until they are verified, doctors
still see the released values, and the worklist marks the order as an
amendment. Once verified, the earlier results are kept as superseded, the
order shows as amended, and the doctor is asked to review it again.

## What the database itself refuses

- Deleting a result, a specimen or an order.
- Changing a result's value, flag, unit or author after it is entered.
- Changing a verified result except to supersede it, or a superseded one at all.
- Verifying a critical value with no call recorded, or by the person who
  entered it.

## Reading

- `GET /api/v1/lab/worklist?stage=collect|receive|enter|verify|released`,
  most urgent first (stat, urgent, routine), then oldest. Released covers the
  last two days.
- `GET /api/v1/lab/orders/{id}`, and `?encounterId=` or `?patientId=`.
  Laboratory staff see results waiting for verification; everyone else sees
  released results only. The patient is checked as the signed-in user, so
  the patient service's branch rules apply. Every read is audited.

## Not done yet

- Analyser interfaces (HL7, ASTM). V1's equipment and quality-control tables
  are kept but unused.
- Printing the barcode label. The barcode is shown on screen.
- Panels of tests. (Each test is charged when ordered; see `docs/billing.md`.)
- The clinical order's own status does not follow the laboratory's.
- Turnaround alerts, and notifying the doctor when results are released.
- Reference ranges by pregnancy or by age in days for newborns.
