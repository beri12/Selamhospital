# Consultation

The doctor's consultation is kept in the clinical service (port 8084,
database `clinical_db`) as an encounter. The Angular **Consultation** screen
opens from the queue board.

## Opening a consultation

On the queue board, a doctor sees **Consult** on tickets that are called or
in the room. This needs `encounter.sign`, which the doctor role holds.

The screen calls `POST /api/v1/encounters` with the patient, the ticket and
any appointment, then moves to the consultation's own address
(`/consultation/{id}`):

- **First time:** a new consultation is started (201).
- **Same ticket again:** whether it's the same doctor pressing twice or a
  colleague, the consultation already open for that ticket is returned (200).
  There is never a second one.
- **Triage link:** the consultation is linked to the newest triage recorded
  for that ticket. The screen shows its level, complaint, vital signs and
  pain score.
- **One open per patient:** a patient can have only one open consultation at
  a facility. If one is still open from another ticket or an earlier day, the
  service refuses with `ENCOUNTER_OPEN`. The screen then lists the patient's
  consultations, so it can be opened and signed or cancelled.

Starting is refused when the facility is not open, when the patient is
merged, deceased or inactive, or when the patient service cannot be reached
(503). The patient is checked with the doctor's own token, so the patient
service's branch rules apply.

## The note

The note is written in sections: history, examination, assessment, plan and
nursing. Each section is saved on its own with
`PUT /api/v1/encounters/{id}/notes`.

- **Versions:** a save never overwrites. It stores a new version that points
  at the version it replaces, with the author's id and name and the time.
  `GET /api/v1/encounters/{id}/notes?section=HISTORY` returns every version,
  newest first.
- **Saving over someone else:** the screen sends the version the writer
  started from. If someone saved the section in between, the save is refused
  with `NOTE_CHANGED`. The screen keeps the writer's text, shows the other
  person's version beside it, and the next save knowingly replaces that
  version. Nobody's text is lost silently.
- **Who writes:** anyone with `encounter.document` writes sections. Doctors
  and nurses both hold it.
- **No AI drafts:** the earlier placeholder screen had a frame for an AI draft
  that nothing filled. It has been removed. No AI is used in the
  consultation.

## Vital signs in the room

`POST /api/v1/encounters/{id}/vitals` takes the same measurements as triage
and refuses the same impossible values. Adult reference flags apply only to
patients aged 18 or over; see `docs/triage.md`.

## Diagnoses

Diagnoses are recorded with `POST /api/v1/encounters/{id}/diagnoses`, which
needs `encounter.sign`.

- **Codes:** each diagnosis has a coding system (`ICD-11` or `ICD-10`), a
  code, the doctor's wording, and a rank, primary or secondary. Codes are
  checked for their **shape only**: `DIAGNOSIS_CODE_SHAPE` catches `I10`
  entered as ICD-11. No code list is shipped, so the service cannot tell
  whether a well-shaped code exists. The facility's coding reference is still
  needed, and a code lookup is not built.
- **Limits:** there is at most one active primary diagnosis
  (`PRIMARY_DIAGNOSIS_EXISTS`). The same code cannot be recorded twice
  (`DIAGNOSIS_DUPLICATE`).
- **Withdrawing:** a diagnosis recorded in error is withdrawn while the
  consultation is open. It stays on the record, struck through, with who
  withdrew it and when. It is never deleted.

## Signing

`POST /api/v1/encounters/{id}/sign` with `{"confirmed": true}`.

- **Who signs:** only the doctor who opened the consultation. Anyone else gets
  403, including another doctor.
- **Confirmation:** without the confirmation the service refuses
  (`SIGN_NOT_CONFIRMED`). The screen asks the doctor to tick "I have reviewed
  this consultation and it is complete and correct". It will not sign while a
  section has unsaved changes.
- **Primary diagnosis required:** a secondary diagnosis alone is not enough
  (`DIAGNOSIS_REQUIRED`).

After signing, the consultation takes **addenda** only:
`POST /api/v1/encounters/{id}/addenda` (needs `encounter.sign`). Each addendum
records its author and time. Editing a section, adding or withdrawing a
diagnosis, recording vital signs or placing an order is refused with
`ENCOUNTER_SIGNED` or `ENCOUNTER_CLOSED`.

## Cancelling

A consultation opened in error is cancelled by the doctor who opened it, with
a reason (`POST /api/v1/encounters/{id}/cancel`). What was written stays on the
record and remains readable. The patient can then have a new consultation.

## What the database itself refuses

The service checks all of the above. Migration V3 adds triggers, so a direct
SQL change is refused too:

- **Encounters:** a signed or cancelled encounter cannot change. No encounter
  is ever deleted, and an encounter keeps its patient, facility and
  clinician.
- **Notes:** notes are insert only. Section notes go only into an open
  encounter; addenda go only into a signed one. (V1 had a rule that silently
  ignored deletes; it is replaced by a trigger that refuses them.)
- **Diagnoses:** a diagnosis can only be withdrawn, and only while the
  encounter is open.
- **Vital signs:** vital signs are insert only.

## Reading

Reading needs `encounter.document` or `encounter.sign`:

- `GET /api/v1/encounters/mine` returns the signed-in doctor's own last 20 at
  the facility, unsigned first, without clinical content.
- `GET /api/v1/encounters/{id}` returns the consultation.
- `GET /api/v1/encounters?patientId=` returns the patient's last 20
  consultations at this facility, with the primary diagnosis.

Both are limited to the facility the user is working at; another facility's
consultation answers `ENCOUNTER_NOT_FOUND`. Both ask the patient service
whether the user may see the patient. Every read and write is audited.

## Events

Events go out on `selam.clinical` through the outbox, keyed by encounter:
`EncounterStarted`, `EncounterSigned`, `EncounterCancelled` and `OrderPlaced`.
They carry identifiers and status only: no note text, no diagnosis, no vital
signs. `OrderPlaced` (version 2) carries the order type, item code and name,
priority, and the ordering clinician's id and name and the time. A medication
order also carries the dose, route, frequency, duration, quantity (as text, so
0.5 arrives exactly), the note and any allergy-override reason: the pharmacy
needs them to dispense. The laboratory reads laboratory orders from it (see
`laboratory.md`) and the pharmacy medication orders (see `pharmacy.md`).

## Orders

`POST /api/v1/encounters/{id}/orders` (needs `order.place`) accepts
laboratory, imaging, medication and procedure orders on an open consultation.
It is limited to the facility and checks the patient.

A medication order also needs `prescription.write` (doctors have it). It names
a medicine in the pharmacy's formulary by its code; the clinical service keeps
a copy from the pharmacy's `MedicineChanged` events (`selam.medicine`) and
refuses an unknown code with `MEDICINE_UNKNOWN` and one no longer listed with
`MEDICINE_INACTIVE`. It gives a dose, a frequency and a quantity to supply
(`MEDICATION_DETAILS_REQUIRED` otherwise), and optionally a route and a number
of days. The order takes the formulary's name for the medicine.

It then passes the allergy check, by the formulary's drug class (the short
built-in list is used only for a medicine with no class). A severe or
anaphylactic allergy to that class blocks it with `PRESCRIBING_BLOCKED`; a
cross-reacting class gives a warning. A blocked order goes ahead only with a
written reason, stored on the order and passed to the pharmacy. No allergy can
be recorded through any API yet, so in practice the check has nothing to
compare against: that is the next gap to close.

A laboratory order must name a test in the laboratory's catalogue that is
offered. The clinical service keeps a copy of the catalogue from the
laboratory's `LabTestChanged` events (`selam.lab-test`), refuses an unknown
code with `LAB_TEST_UNKNOWN` and one no longer offered with
`LAB_TEST_INACTIVE`, and stores the laboratory's name for the test. The
consultation screen's **Laboratory** panel places these orders and shows
their progress and released results (`laboratory.md`).

The consultation screen's **Prescriptions** panel places medication orders,
asks for a reason when the allergy check blocks one, and shows what the
pharmacy verified, rejected and gave (`pharmacy.md`). Orders placed before
this change have no structured dose; the database check that requires one
applies to new orders only.

The **Treatment plans** panel lists the patient's plans and starts one from the
consultation (`treatment-plans.md`). A plan orders nothing.

## Not done yet

- The queue does not follow the consultation: the doctor still presses **In
  room** and **Finished** on the board. Finishing a visit does not need a
  signed consultation.
- Diagnosis code lookup, and a facility code list.
- Allergies, problem list and medication history.
- Prescriptions. Imaging and procedure orders from the screen.
- Break-glass access, and care-relationship checks beyond the facility.
- Inpatient and emergency encounters. Only outpatient consultations from the
  queue have a screen.
