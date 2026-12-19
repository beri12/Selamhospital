# Triage

Triage is recorded in the clinical service (port 8084, database
`clinical_db`). The Angular **Triage** screen opens from the queue board. When
a nurse records a level, the queue reorders for everyone watching it.

## Who decides the level

The nurse or doctor decides the level. The system never works it out, never
suggests one and never changes one. The form labels the level choice "your
decision", and nothing is selected until the nurse picks one.

Vital signs are aids to that decision. For a patient aged 18 or over, each
value outside an adult reference band is flagged:

| Vital | Adult band |
|---|---|
| Temperature | 36.0–37.5 °C |
| Pulse | 60–100 /min |
| Respiration | 12–20 /min |
| Systolic pressure | 90–140 mmHg |
| Diastolic pressure | 60–90 mmHg |
| Oxygen saturation | 95–100 % |

A value below its band is flagged `L`, and `LL` if more than 15% below. A value
above its band is flagged `H`, and `HH` if more than 15% above.

Weight and height are never flagged. For patients under 18, or of unknown
age, nothing is flagged and the screen says why, because adult bands are wrong
for children. The record keeps `adultBands: true/false`, so a reader can tell
whether a missing flag means "in band" or "not assessed against a band".

The bands are general adult reference ranges. They are not a validated
triage instrument, and they need sign-off by the facility's clinical
governance before anyone relies on them.

## The colours

The service accepts `RED`, `ORANGE`, `YELLOW`, `GREEN` and `BLUE`. It does not
define what each colour means. Response times, discriminators, and whether blue
is used at all (some scales use it for "dead" or "not urgent") come from the
scale the facility adopts, such as the national triage guideline. That scale
needs to be configured and signed off before go-live; it is not configured
here. The queue orders tickets red, orange, yellow, then green and untriaged, then blue,
then by arrival. Green and untriaged tickets
rank together, so recording green does not move a patient ahead of anyone.

## Recording

`POST /api/v1/triage` needs `triage.record`, which the nurse and doctor roles
hold.

```json
{
  "patientId": "…", "ticketId": "…", "appointmentId": null,
  "chiefComplaint": "Fever for three days",
  "level": "ORANGE", "painScore": 6, "notes": "…",
  "vitals": { "temperature": 39.2, "pulse": 132, "systolic": 118, "diastolic": 76 }
}
```

Only measured vitals are sent. The service refuses the request when:

- `VALIDATION_FAILED`: no patient, no complaint (or one over 500 characters), an
  unknown level, a pain score outside 0–10, or notes over 2000 characters.
- `BLOOD_PRESSURE_INCOMPLETE`: only one of systolic and diastolic is given.
- `BLOOD_PRESSURE_IMPLAUSIBLE`: diastolic is not below systolic.
- `VITAL_IMPLAUSIBLE`: a value is outside what a living patient can show
  (for example a temperature outside 25–45 °C). This catches typing errors such
  as 392 for 39.2; it is not a clinical range.
- `PATIENT_NOT_FOUND`, `PATIENT_MERGED`, `PATIENT_DECEASED`, `PATIENT_INACTIVE`:
  the patient service is asked with the nurse's own token, so its branch rules
  apply.
- `PATIENT_SERVICE_UNAVAILABLE` (503): the patient service cannot be reached.
  Nothing is recorded blind.
- `FACILITY_NOT_KNOWN` or `FACILITY_INACTIVE`: the facility is not open.

The form sends this call live only. Offline, it is refused rather than
queued, because a level recorded hours late would reorder a queue that has
already moved.

## Records cannot be changed

A triage assessment and its vitals cannot be changed once stored. A database
trigger refuses updates and deletes. A reassessment is a new record, and the
newest one sets the queue position. The record stores who assessed the
patient, by id and by name, and when.

## Reading

- `GET /api/v1/triage?patientId=` returns the last 20 assessments at the
  caller's facility, newest first.
- `GET /api/v1/triage/{id}` returns one assessment.

Both need `triage.record`, `encounter.document` or `queue.call`. Both check the
patient with the patient service and are limited to the caller's facility.
Another facility's assessment answers `TRIAGE_NOT_FOUND`. Every write and read
is audited (`TRIAGE_RECORD`, `TRIAGE_READ`).

## How the queue hears about it

The service writes `TriageRecorded` v1 to `selam.triage` through the outbox, in
the same transaction as the record, keyed by patient. The event carries
identifiers, the level and the time only: no complaint, no vitals and no notes.
Anything else that wants the clinical detail must read it through the API,
with its own authorisation.

The appointment service applies the level to the ticket. It ignores the event,
with a log line, when:

- the ticket is unknown or belongs to another patient;
- the ticket is from another day in the facility's time zone;
- the ticket is no longer waiting or called;
- a newer assessment has already been applied.

An unreadable event, or one with an unknown level, goes to `selam.dlq`. The
appointment service no longer has its own triage endpoint, so the level on the
board always comes from a stored assessment.

## Not done yet

- Paediatric and pregnancy reference bands.
- The facility's triage scale: discriminators and target times per colour.
- An early warning score. `VitalSignRules.earlyWarningScore` exists but is not
  used: it is a simplified score that has not been validated, and it should not
  drive escalation until it is replaced by an approved one.
- (Done since: a consultation opened from a queue ticket links to that
  ticket's newest triage; see `docs/consultation.md`.)
- Triage outside a queue ticket, for example in emergency, is accepted by
  the API without a ticket, but no screen offers it yet.
