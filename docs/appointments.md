# Appointments and the reception queue

The appointment service runs on port 8083 with its own database,
`appointment_db`. It holds clinic sessions, bookings, check-in, and each
clinic's queue for the day. The Angular workstation's **Appointments**,
**Queue** and **Clinic sessions** screens use it through the gateway.

## Where it gets what it knows

The service has no copy of anything it does not own. Three compacted topics
keep local reference tables, so it can answer without calling another service
for every request:

| Topic | Event | Used for |
|---|---|---|
| `selam.facility` | `FacilityRegistered`, `FacilityChanged` (organisation service) | Is the facility open, and what is its time zone. Every date and clinic time is in that zone. |
| `selam.department` | `DepartmentChanged` v1 (organisation service) | Which clinics exist and are active. Only active departments of type `CLINICAL` take sessions and queues. |
| `selam.staff` | `StaffChanged` v1 (identity) | Which users are doctors, at which facilities, and whether they are active. |

Each event carries the whole current state, so a service that starts later
reads only the latest event for each key. An older event never overwrites a
newer one. An unreadable event goes to `selam.dlq`.

Patients are not copied. Before booking, rebooking, adding a walk-in or
checking in, the service asks the patient service for the patient with the
caller's own token. The patient service's branch rules therefore apply. The
appointment service refuses `PATIENT_NOT_FOUND`, `PATIENT_MERGED`,
`PATIENT_DECEASED` and `PATIENT_INACTIVE`, and answers
`PATIENT_SERVICE_UNAVAILABLE` (503) rather than booking blind. Screens show
names by sending a list of ids to `POST /api/v1/patients/summaries`. That call
returns name, sex, age and MRN, and marks restricted records with
`restricted: true` and nothing else.

## Clinic sessions

A session is one doctor, one clinic, one weekday, start and end times in
local time, a slot length from 5 to 240 minutes, an optional room, and a first
and optional last day. The service refuses the following:

- `SCHEDULE_TIMES`, `SCHEDULE_DATES`: end before start, last day before first.
- `DOCTOR_NOT_KNOWN`, `DOCTOR_NOT_HERE`, `DOCTOR_UNAVAILABLE`: not a doctor,
  not assigned to this facility, or suspended.
- `DEPARTMENT_NOT_KNOWN`, `DEPARTMENT_NOT_CLINIC`, `DEPARTMENT_INACTIVE`.
- `SCHEDULE_CLASH`: the doctor already has an overlapping session on that
  weekday for overlapping dates, at any facility. A per-doctor lock stops two
  administrators from creating clashing sessions at the same time.

A session is never edited. It is ended: you set its last day, and then add a
new one. Ending is refused with `SCHEDULE_HAS_BOOKINGS` while live
appointments remain after the new last day.

## Slots and booking

Slots are not stored in advance. The day view (`GET /doctors/{id}/day?date=`)
works them out from the sessions that run that day, and marks each slot
`FREE`, `BOOKED` or `PAST`. A slot row is written only when a booking takes
it. `UNIQUE (doctor_id, slot_start)` is what prevents a double booking: two
desks booking the same slot get one appointment and one `SLOT_TAKEN`. The
concurrency test checks this with 8 parallel bookings.

The service also refuses these:

- `SLOT_NOT_IN_SCHEDULE`: the start time is not a slot boundary of a session
  that runs that day.
- `SLOT_IN_PAST`.
- `PATIENT_ALREADY_BOOKED`: the patient already has a live appointment at that
  time. A partial unique index enforces this.
- `SAME_SLOT`: a reschedule to the slot the appointment already holds.

A reschedule moves the appointment to a new slot (and optionally another
doctor) in one transaction and releases the old slot. A cancellation needs a
reason and releases the slot. **Did not attend** is allowed only once the slot
has started (`NOT_YET_DUE`). Each change is recorded as an outbox event on
`selam.appointment` (`AppointmentBooked`, `AppointmentRescheduled`,
`AppointmentCancelled`, `AppointmentMissed`, `AppointmentCheckedIn`) and in
the audit trail.

## Check-in and the queue

Check-in is allowed on the appointment's own local day only (`NOT_TODAY`). It
issues a ticket in the clinic's queue for today. A walk-in gets a ticket the
same way, with no appointment. A ticket number is the clinic code without
punctuation, cut to 6 characters, then a daily sequence: `OPD-GEN` gives
`OPDGEN-001`. A patient can hold only one waiting ticket per queue
(`PATIENT_ALREADY_QUEUED`).

A ticket has no triage level until a nurse or doctor records a triage
assessment in the clinical service (see `docs/triage.md`). The queue takes
the level from its `TriageRecorded` event. (V1 of
the schema defaulted every ticket to green. That made an unassessed patient
look assessed, so migration V3 removed the default. Older rows are left as
they were.) The board puts red, orange and yellow first. Green and not yet
triaged come next, together, in order of arrival, so nobody waits longer for
not having been assessed. Blue comes last. Within a level the order is by
arrival. What each colour means, and whether blue is used at all, is for the
facility's adopted triage scale to define; see `docs/triage.md`. **Call next** takes the first waiting ticket with
`FOR UPDATE SKIP LOCKED`, so two doctors pressing it at the same moment call
two different patients. A ticket moves
`WAITING → CALLED → IN_ROOM → SERVED`. It can be marked `ABANDONED` ("Left")
while it is waiting or called. Any other move is `TICKET_STATE`. A ticket from
an earlier day cannot be acted on (`TICKET_EXPIRED`). `QUEUE_EMPTY` is the
answer when nobody is waiting.

| Action | Permission |
|---|---|
| Add, end sessions | `schedule.manage` (super, hospital and branch administrators) |
| Book, move, cancel | `appointment.manage` (reception) |
| Check in, add a walk-in | `queue.manage` (reception) |
| Read one's own appointments for a day (`GET /appointments/mine?date=`) | `queue.call` (doctors, nurses) |
| Call, call next, in room, finished | `queue.call` (doctors, nurses) |
| Left | `queue.call` or `queue.manage` |
| Triage level | `triage.record` (nurses, doctors), recorded in the clinical service |
| See the board | any of `queue.manage`, `queue.call`, `triage.record` |

Every action also needs the user's current facility to be one they are
assigned to, known to the service, open, and with a time zone. Records of
other facilities answer 404.

## Live updates

`GET /api/v1/clinics/{id}/queue/stream` is a server-sent event stream. It sends
`ready` on connect, `queue` when the board changes (after the transaction
commits), and a comment every 10 seconds so proxies keep it open. The gateway
allows 15 seconds of silence. **Events carry the clinic id and nothing else.**
The screen then fetches the board again through the normal API, so every row
passes the same access checks and no patient data travels on the stream.

The browser's `EventSource` cannot send an `Authorization` header, so the
workstation reads the stream with `fetch`. It renews the token on a 401,
reconnects with backoff, and shows "Reconnecting" while it is down.

## Offline

Queue and booking writes are marked `LIVE_ONLY` in the workstation. When the
link is down they fail with a message instead of going into the offline write
queue. Replayed an hour later, "call next" would call a patient who has gone
home, and a booking could take a slot someone else was promised at the desk.

## Not done yet

- **Fan-out is per instance.** With more than one appointment-service
  instance, a change made on one instance reaches only the streams connected to
  it. The board also polls every 30 seconds, so the others catch up within that
  time. Publishing through Redis or a `selam.queue` consumer group fixes this.
  The topic is created, but nothing reads it yet.
- Reminders (SMS and app notifications) are not sent. That waits for the
  notification service.
- When two patient records are merged, the merged record's future
  appointments are not moved to the surviving record. Check-in refuses them
  with `PATIENT_MERGED`, so the desk books again.
- There is no public waiting-room display (ticket numbers on a TV) yet.
- A facility registered before the time-zone column existed has no time zone
  until its next `FacilityChanged` event. Until then, the service refuses work
  there with `FACILITY_TIME_ZONE_UNKNOWN`.
- Doctors' leave and one-off session cancellations are not modelled. End the
  session and add it again.
