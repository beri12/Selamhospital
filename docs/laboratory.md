# Laboratory

The laboratory service (port 8085, database `laboratory_db`) keeps the
laboratory's test catalogue and the work on each order: the specimen, its
barcode, the results, their verification and release, and the doctor's
review. In Angular, the **Laboratory** screen is the worklist, **Tests and
ranges** is the catalogue, **Analysers** lists the connected machines, and the consultation has a **Laboratory** panel.

## Who does what

| Permission | Held by | Allows |
|---|---|---|
| `lab.catalogue.manage` | pathologist, super admin | Add and change tests, analytes and ranges; register analysers |
| `lab.collect` | nurse, laboratory technician, pathologist | Collect a specimen and print its barcode |
| `lab.process` | laboratory technician, pathologist | Receive specimens, reject them, enter results, accept an analyser's readings |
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

## Starting the catalogue

**Add from the list of common tests** (`GET/POST /api/v1/lab/tests/starter`)
copies common tests from `catalogue/starter-tests.psv` into the laboratory's
own catalogue. A copy is **not offered** until someone opens it, checks it and
ticks Offered. Its specimen, container, unit, decimals and turnaround are
suggestions, and it has no ranges and no LOINC codes. Tests already in the
catalogue are left as they are.

HIV tests, crossmatching, antibody identification, transfusion reactions and
genetic tests are left out on purpose: consent, confirmation and the second
identity check they need are not built.

A test and each thing it measures can carry a **LOINC code**, which the
laboratory looks up itself. A wrong check digit is refused (`LOINC_MISTYPED`);
nothing checks that a valid code is the right one.

**Give the same analyte code to the same measurement in every test.** That is
how a panel is known to contain a single test: hemoglobin is `HGB` both alone
and in the blood count.

## Finding a test

`GET /api/v1/lab/tests/search?q=&department=` finds offered tests by name,
code, LOINC code, other names, what they measure, department and specimen.
Case, punctuation and British or American spelling do not matter. Finding a
panel by its name also lists the single tests inside it.

- Similar spellings are offered only when nothing matches as typed, and the
  screen says so.
- With nothing typed, it lists the person's favourites and the tests they
  ordered most in the last 180 days. Recent searches are kept in the browser's
  memory only.
- The index is `lab_test_terms`, with PostgreSQL's `pg_trgm`, which migration
  V5 creates. The database user must own the database, as in the supplied setup.
- It is in the consultation, on **Laboratory tests**, and in the search field at
  the top of every workstation page. The mobile apps do not have it yet.

## Ordering several tests

`POST /api/v1/encounters/{id}/orders/laboratory` orders up to 30 tests with one
priority, clinical indication and note. All are placed, or none. On the screen,
a panel takes the place of the single tests it already measures. The service
refuses the same test twice in one request, but does not itself know which panel
contains which test. The indication and note now reach the laboratory.

## Collecting specimens

The **To collect** step lists patients, most urgent first, with every specimen
each one needs, its container and how to take it. It can be narrowed to one
specimen, and a scanned patient card opens that patient. It refreshes each
minute.

1. **Identity.** The patient says their full name, and the collector confirms
   it matches. If the patient cannot answer, a relative or a member of staff who
   knows them does, and is named. A second identifier is also needed: the
   patient's card or record number, or the date of birth they give. The service
   compares these with the record and refuses a mismatch (`IDENTITY_MISMATCH`).
   A scanned card alone is never enough. The screen does not show the date of
   birth on the record. A record with no card and no date of birth needs one
   recorded before a specimen can be taken.
2. **Collection.** The ticked tests are recorded together, or none
   (`POST /api/v1/lab/collection`). Each test gets its own barcode and tube.
3. **Labels** (50 by 25 mm, Code 128) are printed before leaving the patient.
   Each printing is kept, and printing one again needs a reason
   (`POST /api/v1/lab/labels`). Choose the label printer in the browser's print
   window, with margins off and scale 100%.

If a specimen cannot be taken, the reason is recorded
(`POST /api/v1/lab/collection/problems`). The order keeps waiting, and the
doctor sees the reason in the consultation. A rejected specimen returns to the
list marked **Collect again**, with the laboratory's reason.

On receipt the technician records the specimen's **condition**. Anything other
than good stays visible beside the results; rejecting it is still a separate
step. Who confirmed the identity, and how, is kept with the specimen and cannot
be changed (migration V6).

The earlier `POST /api/v1/lab/orders/{id}/collect` is gone, because it recorded
a specimen without checking who it came from.

## From order to release

1. **Ordered.** The doctor orders from the consultation. The clinical service
   publishes `OrderPlaced`; the laboratory makes one order from each
   laboratory `OrderPlaced` (version 2), once even if the event arrives
   twice. A code the laboratory does not have, or a test not offered, makes
   an order marked **refused**, with the reason, which the doctor sees.
2. **Collected**, after the identity check above. A barcode is issued:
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

## Results from analysers

An analyser can send its results over the network instead of someone retyping
them. It never enters or releases a result: its readings wait against the
specimen's barcode until a technician accepts them. From there everything in
the steps above applies unchanged: flags, critical calls, the second person and
verification.

### Connecting one

1. **Open a port.** Both are closed unless set, on the laboratory service:

   | Variable | Default | Use |
   |---|---|---|
   | `LAB_ANALYSER_HL7_PORT` | -1 (closed) | HL7 v2 `ORU^R01` over MLLP; usually 2575 |
   | `LAB_ANALYSER_ASTM_PORT` | -1 (closed) | ASTM E1394 records in E1381 frames, over TCP |
   | `LAB_ANALYSER_BIND` | `0.0.0.0` (every address) | The address to listen on; set it to the one on the laboratory network |

2. **Register it** on the **Analysers** screen: its name, protocol, the sender
   name it puts in its messages (HL7 `MSH-3`, ASTM header), optionally its IP
   address, and which of its codes is which of the laboratory's analytes.
3. **Set the analyser** to send to that address, with the specimen's barcode as
   the sample number.

An unregistered or inactive sender is refused (HL7 `AR`, ASTM NAK) and only
logged. A message is acknowledged only once it is stored, and the same message
sent again is stored once.

### What is never guessed

A reading that cannot be used is shown with the reason and is not filled in:
a value that is not a plain number (`>25`), a unit that is missing or is not the
catalogue's (nothing is converted), a result the analyser does not call final,
a code nobody has matched, a record number belonging to another patient, or
two values for one analyte in one message. The newest reading counts, even when
it cannot be used, so an older value does not quietly stand in for it.

Numbers are rounded to the analyte's decimal places, and the value as sent stays
on the screen. The stored value comes from the reading the server holds, not
from the browser, and the result keeps the analyser's name. A reading that
arrives after a result is saved is only offered.

A barcode nobody issued, and control runs, are matched to no patient. The
Analysers screen lists them: unknown barcodes under **Results with no usable
specimen**, and all messages with **Show everything**. Raw messages and any patient name
in them are not kept.

### Limits, before real use

- **No real analyser has been connected.** The tests use
  `tools/analyser-simulator` and messages written from the standards. Each real
  model has its own variations and must be tested against its interface manual,
  and its results compared with its own printout, before anyone relies on it.
- **Neither port is encrypted or signs anyone in**: that is how these protocols
  are. The sender name and IP address are checks, not security. Keep analysers
  and these ports on a network of their own.
- Behind Docker or another address translator the service may not see the
  analyser's own address; leave the IP address blank there.
- A serial-only analyser needs a serial-to-ethernet converter.
- Orders are not sent to the analyser, and it cannot ask for them (host query):
  the tests are chosen at the analyser.
- Control runs are kept but not judged; the quality-control table is unused.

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
- `GET /api/v1/lab/orders/to-review` lists the released results of the
  signed-in doctor's own orders that nobody has reviewed yet, without values.
- `GET /api/v1/lab/orders/{id}`, and `?encounterId=` or `?patientId=`.
  Laboratory staff see results waiting for verification; everyone else sees
  released results only. The patient is checked as the signed-in user, so
  the patient service's branch rules apply. Every read is audited.

## Not done yet

- One tube shared by several tests. Each test has its own barcode and tube.
- Printing labels from the phone, and scanning a card with its camera. The card number is typed there.
- Sending orders to analysers, and quality control (V1's quality-control table
  is kept but unused). See the limits above.
- Printing the barcode label. The barcode is shown on screen.
- Prices in the test search. (Each test is charged when ordered; see `docs/billing.md`.)
- Cancelling or changing an order, choosing another ordering doctor, and an expected collection date.
- Importing a catalogue from a file, SNOMED CT, checked UCUM units, and FHIR.
- Structured organisms and sensitivities; cultures are reported in words.
- The clinical order's own status does not follow the laboratory's.
- Turnaround alerts, and notifying the doctor when results are released.
- Reference ranges by pregnancy or by age in days for newborns.
