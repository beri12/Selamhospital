# Admission, transfer and discharge

The admission service (`backend/admission-service`, port 8088, database
`admission_db`) keeps the facility's wards and beds, the requests for a bed,
each inpatient stay, moves between beds and the three steps to discharge.
Behind the gateway it answers `/api/v1/wards/**`, `/api/v1/beds/**` and
`/api/v1/admissions/**`. In the workstation: **Wards and beds** (`/wards`),
one stay at `/admissions/{id}`, and an **Admission** panel in the consultation.

## Who does what

| Step | Permission | Roles that hold it |
|---|---|---|
| Set up wards and beds | `ward.manage` | Super admin, hospital admin |
| Ask for admission | `admission.request` | Doctor, medical director, super admin |
| Admit, move, discharge, set a bed's state | `admission.manage` | Nurse, hospital and branch admin, super admin |
| Sign the discharge summary | `encounter.sign` | Doctor, medical director |
| Clear the bill as paid | `billing.collect` | Cashier, accountant |
| Clear the bill as deferred | `billing.approve` | Billing supervisor (accountant) |

The permissions come from identity migration `V11__admission_permissions.sql`
for existing organisations and from `SystemRole` for new ones. The screens hide
what a role cannot do, but every rule is checked by the service.

## The flow

1. **Request.** The doctor asks for admission from the consultation: ward kind,
   urgency (routine, urgent, emergency) and reason. The patient must be active
   (`PATIENT_DECEASED`, `PATIENT_MERGED` and `PATIENT_INACTIVE` refuse). A
   patient has at most one waiting request (`REQUEST_WAITING`, enforced by a
   unique index). The bed board lists waiting requests, emergencies first.
2. **Admit.** The nurse picks a request, then a free bed. The bed row is locked
   while it is filled; a bed that is occupied, being cleaned, kept for
   isolation or out of service is refused (`BED_NOT_FREE`). The database keeps
   one live assignment per bed, one per admission, and one live admission per
   patient (`ALREADY_ADMITTED`). The doctor who asked becomes the attending
   doctor. Emits `PatientAdmitted` v1.
3. **Move.** A move needs a free bed and a reason. The old bed goes to
   cleaning. Emits `PatientTransferred` v1.
4. **Discharge summary.** Signed by a doctor; once signed it is kept as written
   (`SUMMARY_SIGNED`, and a database trigger). The stay becomes
   *discharge planned*.
5. **Bill.** Billing records the bill settled with an invoice or receipt
   number, or a supervisor records it deferred with the arrangement
   (`SUPERVISOR_REQUIRED` for a cashier). Named and audited.
6. **Discharge.** Refused without the signed summary (`SUMMARY_REQUIRED`) or
   the cleared bill (`CLEARANCE_REQUIRED`). Records the destination (home,
   referred, against advice, deceased). The bed goes to cleaning. Emits
   `PatientDischarged` v1. A discharged stay is immutable (trigger
   `adt_guard`), and transfers and bed assignments are kept as written.

A bed's state is set by hand to free, being cleaned, kept for isolation or out
of service; isolation and out of service need a note. It can never be set to
occupied by hand, nor changed while someone lies in it (`BED_OCCUPIED`).

Every request, admission, move, signature, clearance and discharge is audited
through `@Audited`. The events on `selam.admission` carry identifiers, ward and
bed only: never the reason or the summary.

## The ward team in the clinical record

The clinical service reads `PatientAdmitted`, `PatientTransferred` and
`PatientDischarged` (`StayConsumer`) and keeps each stay's state. While a
patient is admitted at a facility, and for twelve hours after discharge, its
clinicians are in the patient's care team (`ADMITTED` in
`docs/security.md`). A late event never reopens a discharged stay.

## Gaps

- **Bed days are not billed.** No charge is raised for the stay; financial
  clearance is a human check by billing staff against the patient's invoices,
  and the screen says so.
- **No bed reservation or waiting-list expiry**, no ward closures from the
  screen, no handover, nursing observations or medication administration yet
  (the next module).
- The clinical service's stay consumer is tested by calling it directly; in
  the browser test the patient was already in the care team through the queue,
  so the Kafka path from admission to clinical was not checked there.

## Tests

- `AdmissionFlowIT` (PostgreSQL in Testcontainers): the whole flow with the
  beds following; two admissions racing for one bed (exactly one wins);
  duplicate requests and admissions; permissions, another branch, a deceased
  patient, beds out of use, cancelled requests; the database guards. With the
  clearance check removed, the flow test failed; the code was restored.
- `CareAccessIT.inpatientStays`: admitted patients are in the care team;
  thirteen hours after discharge they are not; a late transfer does not reopen
  the stay.
- Karma: the bed board, the stay page and the consultation panel.
- Playwright `w05-inpatient-admission.spec.ts` (brief workflow 5).
