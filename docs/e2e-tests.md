# End-to-end tests

Browser tests of the brief's mandatory workflows (section 50), run against the
real services: the Angular workstation, the gateway, eight data services,
PostgreSQL, Kafka and Redis. Nothing is mocked except the printer. Each test
signs in as the people who do the work, each in a browser context of their own,
and drives the screens they use.

They live in `frontend/e2e/` and use Playwright.

## What is covered

| Brief workflow | Spec | What the test does |
|---|---|---|
| 1. Register patient → MRN → print barcode card → scan → create visit | `w01-registration-card.spec.ts` | The receptionist registers a patient, opens the record and prints the first card. The test reads the printed card's master identifier and Bole MRN. Scanning the card number opens the record, and a misread digit is refused by the check character. The patient is found by MRN and added to the clinic queue with a ticket. The Piassa desk recognises the card as one of the organisation's, but does not open a Bole record (workflow 19 for the card). |
| 2. Book appointment → arrival → triage → consultation | `w02-appointment-consultation.spec.ts` | Reception books the doctor's first free slot and checks the patient in, which issues a ticket. The nurse triages from her board. The doctor sees the level, calls the patient to room R4, opens the consultation with the triage on top, saves history and plan, adds an ICD-11 diagnosis and signs. Signed sections are no longer editable, and the visit is finished on the board. |
| 3. Prescription → pharmacy verifies → payment → dispensing → stock deduction | `w03-prescription-dispensing.spec.ts` | The doctor prescribes amoxicillin; the pharmacist verifies it and is shown "Waiting for payment" with no Dispense control, and the API refuses with `PAYMENT_REQUIRED`; stock is untouched. The cashier finds the 262.50 charge "verified by the pharmacy", issues the invoice and takes 300 in cash with 37.50 change. The pharmacist checks again, sees it paid against the invoice number, and gives 21 capsules from the batch expiring first. The shelf holds 21 fewer, the doctor sees it dispensed and the shift closes level. A second test: the cashier is refused a deferral; the accountant defers payment with a reason, the pharmacist sees who released it and why and dispenses, and the invoice is still owed. |
| 4. Lab order → collection → result entry → approval → doctor review | `w04-laboratory.spec.ts` | The doctor orders a blood count. The nurse collects the specimen and gets a barcode. The technician scans it in, enters haemoglobin 11.2 and sees it flagged low against the adult male range. The doctor cannot see the result before release. The pathologist verifies and releases it, and the doctor reads it and records the review. |
| Laboratory analyser (`docs/laboratory.md`) | `laboratory-analyser.spec.ts` | An analyser nobody registered is refused. The pathologist registers a simulated one over HL7 and one over ASTM and matches its code to haemoglobin. It sends `>25`: the technician sees it waiting, with why it cannot be used, and nothing is filled in. The run is repeated as 11.24 over ASTM; the technician accepts 11.2, flagged low, and the doctor still sees nothing. A result for an unknown barcode is listed on the Analysers screen. The pathologist verifies, and the doctor's result is marked as from an analyser. |
| 5. Admission → bed → transfer → discharge | `w05-inpatient-admission.spec.ts` | The administrator sets up a ward with two beds. The doctor asks for an emergency admission from the consultation; a nurse is refused asking. The nurse finds the request on the bed board and admits to bed M1, and a second patient is refused that bed (`BED_NOT_FREE`). The nurse moves the patient to M2 with a reason; discharge stays disabled. The doctor signs the summary, the cashier (offered no deferral) records the bill paid, and the nurse discharges home. M2 shows as being cleaned, and the nurse sets it free. |
| 6. Ward round order → observations → medication administration | `w06-nursing-observations-mar.spec.ts` | A patient with no queue ticket is admitted; the doctor can start an inpatient encounter only once the admission reached the clinical service, and orders amoxicillin. A doctor is refused giving a dose. The nurse sees the patient on the station with no observations, records a full set and is shown score 12, high, and told to escalate. The nurse gives the ordered 500 mg against the record; a second dose at once is stopped with "less than an hour ago" and asks why it is due again. The station puts the patient's score first. |
| 7. Invoice → itemised billing → split payment → receipt → reconciliation | `w07-billing-split-payment.spec.ts` | The lab order's charge is on the open invoice; the cashier adds the consultation and issues the invoice at 300.00, which freezes the lines. The cashier takes 120 in cash with change, gets a refusal for Telebirr (not connected), and takes 180 by bank transfer with its reference. Each payment gets its own receipt, and the invoice is paid. The shift closes 5 birr short and cannot close without a note. The accountant sees the variance and the totals by method, and a doctor is refused the invoice list. |
| 13. Completed clinical service → charge capture → invoice reconciliation | `w13-charge-capture.spec.ts` | The laboratory completes a blood count and the pharmacy verifies 15 capsules. The cashier types in nothing: the invoice holds exactly those two charges at the approved prices (337.50). It is paid in full, the pharmacy then gives the capsules, the shift closes level, and the accountant's view agrees. |
| Treatment plans (`docs/treatment-plans.md`) | `treatment-plans.spec.ts` | The doctor starts a plan for hypertension from the consultation, with a goal, two steps and a review due today. The nurse opens it from the patient's record, adds progress and marks a step done, and is offered no way to change the plan. The doctor finds it in their list as due, records the review with a new date, cannot complete it while the goal is open, marks the goal met and completes it. For a patient the doctor is not caring for, the panel shows no plans until emergency access is opened with a reason. |
| Security: care relationship and break-glass (`docs/security.md`) | `security-break-glass.spec.ts` | A second doctor opens a consultation for a registered patient who is not attending and has no one caring for them. The screen refuses and asks for a reason; a one-word reason is not accepted. With a real one the record opens with the "Emergency access until" warning. A doctor is refused the review list. The medical director finds the opening with its reason, cannot mark it not appropriate without a note, marks it appropriate, and sees it under the reviewed ones with their name. |

## Gaps the tests do not hide

- **Workflow 3, refunds.** A paid item cannot be rejected, and a medicine
  rejected after its invoice was issued stays charged: neither refunds nor
  credit notes are built. The tests do not exercise either.
- **Workflow 13, "completed" service.** Medicines are charged when the
  pharmacist verifies them, before they are given, so the patient can pay
  first. A laboratory test is charged when it is ordered, not when its result is
  released (`docs/billing.md`). The test completes the test before billing, so
  the invoice is right in this flow, but a cancelled order would still be
  charged.
- **Workflow 5, bed days.** The stay is not charged; the cashier records the
  bill as cleared by hand (`docs/admission.md`).
- **Workflow 6, controlled medicines and witnesses** are covered by
  `NursingIT`, not the browser: the test world has one nurse.
- Workflows 8 to 12 and 14 to 20 have no modules yet, so no tests.

## Running them

Build the backend jars, start the stack, then run Playwright from `frontend/`:

```bash
cd backend && mvn -B -q install -DskipTests
```

```bash
cd frontend && e2e/stack.sh up
```

```bash
cd frontend && npm run e2e -- --trace off
```

```bash
cd frontend && e2e/stack.sh down
```

`e2e/stack.sh up` needs Docker and Java 21. It starts PostgreSQL, Kafka and
Redis in containers with fresh databases, starts every service from its jar,
and waits until all nine report started. Logs go to `frontend/e2e/.stack/logs/`.

Playwright starts the Angular dev server on port 4300, proxied to the gateway on
8080. Environment variables change the defaults:

| Variable | Default | Use |
|---|---|---|
| `E2E_BASE_URL` | `http://localhost:4300` | Test an app that is already running; Playwright then starts no dev server |
| `E2E_GATEWAY` | `http://localhost:8080` | Where set-up calls go |
| `E2E_CHROMIUM` | Playwright's own browser | A Chromium binary to use instead |
| `E2E_BOOTSTRAP_PASSWORD` | the stack's default | The bootstrap administrator's first password, if the stack was started with another |

### What the set-up makes

`e2e/support/global-setup.ts` runs once per fresh stack, through the same APIs
the administration screens use:

- the organisation profile, and Selam Bole and Selam Piassa hospitals
- the general outpatient clinic, with the doctor's sessions from 00:00 to 23:45
  every day
- fourteen staff, one per role the workflows need
- approved cash prices for a consultation, a blood count and amoxicillin, each
  drafted by one accountant and approved by another
- the blood count with adult haemoglobin ranges, and amoxicillin with 2,000
  capsules in stock

It records what it made in `frontend/e2e/.stack/world.json`. A second run
against the same stack reuses it. Every test registers its own patients, with a
family name no earlier run used, so runs do not see each other's patients. A
test closes any cashier shift that an interrupted earlier run left open before
it opens its own.

The tests use test data only: made-up patients and test passwords. They must
never be pointed at a production gateway.

## What was verified

On a fresh stack, all six passed, then passed again on the same stack. With
the payment gate, workflow 3 became two tests; all seven passed on one stack
(51 seconds). With care-relationship checks, the tests that open a
consultation through the API first check the patient in with a walk-in ticket
(`consult` in `support/api.ts`), as the clinic does; all eight, with the
break-glass test, passed on one stack. With admission, all nine passed on one
stack (1.1 minutes); with nursing, all ten (1.2 minutes).

The payment gate was checked the same way at the service level: with the
pharmacy's "not yet paid" refusal removed, two `PharmacyFlowIT` tests failed.
The code was then restored.

To check that they can fail, a fault was planted in the cashier screen: the
change shown was one birr too much. Workflows 3 and 7 both failed on it ("Change
38.50", where 37.50 was expected). The code was then restored.

The first run found a real defect: patient search did not match MRNs, though the
reception and appointment screens say they search by MRN. Search now matches a
whole MRN in any letter case, and the father's name.
`PatientAccessIT.searchByMedicalRecordNumber` covers this, including that
another organisation cannot find the patient by MRN.
