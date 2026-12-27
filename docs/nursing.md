# Nursing: observations and the medication administration record

Built in the clinical service (`clinical/nursing`), behind the gateway at
`/api/v1/nursing/**`. In the workstation: **Nursing station** (`/nursing`) and
each inpatient's ward chart (`/nursing/patients/{id}`), also reached from the
stay page. Both are for patients admitted at the user's facility
(`NOT_ADMITTED` otherwise), and both pass the care-relationship check
(`docs/security.md`); the clinical service learns of admissions from the
admission service's events (`docs/admission.md`).

## Permissions

| What | Permission | Roles |
|---|---|---|
| Record observations, mark one in error | `observation.record` | Nurse, doctor, medical director, super admin |
| Give or withhold a dose, witness, mark one in error | `medication.administer` | Nurse, super admin |
| Read the chart and the record | either of those, or `encounter.document` | |

From identity migration `V12__nursing_permissions.sql` and `SystemRole`.

## Observations and the early warning score

A set holds respiratory rate, oxygen saturation with air or oxygen, blood
pressure, pulse, consciousness (alert, new confusion, voice, pain,
unresponsive), temperature and a pain score. Values outside physiological
limits are refused as typing errors; a saturation needs air or oxygen
(`OXYGEN_REQUIRED`); the time may be up to twelve hours back, never in the
future.

The score (`EarlyWarning`) uses the published NEWS2 bands and saturation
scale 1: total 0–4 low, any single parameter scoring 3 low-medium, 5–6
medium, 7 or more high. Only a complete seven-parameter set is scored; a
partial set is recorded as **incomplete**, never scored as if the missing
values were normal.

What this is not:

- **Not validated for clinical use here.** The bands follow the published
  chart, and `EarlyWarningTest` checks each band edge, but the facility's
  clinical governance must confirm the score and its escalation policy before
  it is relied on.
- **Scale 2** (target saturation 88–92% in hypercapnic respiratory failure) is
  not built: such patients score too high.
- **Adults only.** Children and pregnant women need their own charts
  (paediatric early warning, obstetric charts); they are not built.
- **No automatic escalation.** The screen tells the nurse to escalate as the
  facility's policy says; nobody is paged, because there is no notification
  service. `ObservationRecorded` carries the score and risk, not the values,
  for when there is.

The nursing station lists admitted patients with the highest latest score
first, and says when a patient has no observations this stay.

## The medication administration record

The record lists the medication orders placed during the current stay that
are still active (placed or in progress, and within their course). Doctors
order on an inpatient encounter as on any other (`docs/consultation.md`).

Recording a dose:

- **Given**: the ordered dose unless the nurse enters another. Refused with
  `ALLERGY_OVERRIDE_REQUIRED` when the patient's recorded allergy blocks the
  medicine's class (the same check as prescribing), unless a reason of at
  least ten characters is written; with `RECENTLY_GIVEN` when the same order
  was given in the last hour, unless a reason is written. Frequencies are free
  text, so the record cannot compute when a dose is due; this hour is the
  guard against giving twice.
- **Not given**: with a reason (refused, nil by mouth, not available, held,
  off the ward, other with a note).
- **Controlled medicines** are recorded as *awaiting a second nurse*. A second
  nurse, signed in themselves, witnesses within the hour (`OWN_DOSE`,
  `WITNESS_TOO_LATE`). The database refuses a controlled dose given and
  recorded without one.
- **Idempotency.** Each dose carries a key made when the nurse presses the
  button. The same key again is the same dose; it is how the nurse app's
  offline replay (`docs/mobile.md`) avoids a double dose. A key used by
  someone else, or for another order, is refused.

Observations and doses are kept as written (trigger `nursing_guard`): a wrong
entry is marked *entered in error* with a reason, once, and stays visible
struck through. `MedicationAdministered` carries identifiers, the medicine code
and the outcome.

## Gaps

- **No ward stock.** A dose given is not taken from a ward cupboard, and the
  pharmacy's dispensing to the ward is not linked to it.
- **No wristband or product scan on the web.** The nurse app requires both
  before the give button works (`docs/mobile.md`); the workstation relies on
  the nurse. The server cannot tell either way.
- **No due-time schedule**, no fluid balance, nursing care plans or handover
  notes. The doctor's treatment plans are on the chart (`docs/treatment-plans.md`).
- Reasons for marking an entry in error are asked in a browser prompt.

## Tests

- `EarlyWarningTest`: ten observation sets across the band edges, and an
  incomplete set.
- `NursingIT` (PostgreSQL in Testcontainers): scoring, the station order,
  refusals (future time, impossible values, air or oxygen, not admitted,
  another branch, a receptionist), entered in error and the guards; the record
  for this stay only, the ordered dose, an offline replay that stays one dose,
  a reused key, the hour between doses, not given needing a reason, an order
  from before the stay or past its course, a doctor refused, the allergy block
  and its override; a controlled dose waiting for a witness, the nurse unable
  to witness their own, a witness too late. With the allergy block removed the
  test failed; the code was restored.
- Unit tests (Vitest): the ward chart and the station.
- Playwright `w06-nursing-observations-mar.spec.ts` (brief workflow 6), on a
  patient with no queue ticket, so the care team comes from the admission
  event over Kafka.
