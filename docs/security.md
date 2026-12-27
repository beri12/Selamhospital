# Security and data governance

## Authentication

The identity service issues the platform's tokens (see
`decisions/0004-identity-service-issues-tokens.md`). Passwords are hashed with
Argon2id. Access tokens are RS256, last fifteen minutes, and are verified by every
service against the published key set. Refresh tokens rotate on every use, and
presenting a used one revokes the whole session. Five failed attempts lock an
account for fifteen minutes. Shared workstations lock after ten idle minutes.

### Authenticator (MFA)

Time-based one-time codes are available to every user and **required** for
clinical, financial and administrative roles: the administrators, doctor,
nurse, pharmacist, laboratory roles, radiologist, medical records, medical
director, cashier, accountant, insurance officer and auditor, and any role an
organisation creates itself (`selam.identity.mfa.required-roles`,
`custom-roles-require`).

- An enrolled user is asked for a code at every sign-in, as before.
- A user who needs one and has none may keep signing in with a password for
  the **grace period** (`MFA_GRACE_PERIOD`, seven days). It runs from the first
  sign-in that found them without one, and is kept: removing an authenticator
  later does not start a new one. The workstation shows the date.
- After it, a password alone gives an **enrolment-only** token: no roles, no
  permissions, and the claim `mfa_enrolment_only`. Every service refuses it
  everywhere except identity's `me`, `mfa/totp`, `mfa/totp/confirm` and
  `logout` (`selam.security.mfa-enrolment-paths`; the shared `SecurityConfig`
  applies the rule). Each such sign-in is a security event
  (`MFA_ENROLMENT_ONLY`).
- Confirming the authenticator proves a code in that session, so its next
  refresh carries full access with `amr` `otp`. The workstation goes straight
  on to the user's work.

Recovery from a lost phone is an administrator's reset, as before.

## Authorisation

Three checks must all pass before a clinical read or write:

1. Role. Does this role hold the capability.
2. Facility. Is the user assigned to the facility that owns the record.

Facility assignments are checked against the organisation's facilities.
Identity keeps a copy of them from the organisation service's events.
- **Granting:** an administrator can grant only a facility that is in that
  copy, belongs to the organisation and is open. Otherwise the request is
  refused with `FACILITY_NOT_KNOWN` or `FACILITY_INACTIVE`.
- **Closing:** a facility that closes stays assigned but leaves the access
  token at the next refresh, within fifteen minutes. A session working there
  moves to the user's primary facility or another open one, and signing in or
  switching to it is refused (`FACILITY_INACTIVE`). If it reopens, access
  returns without reassigning anyone.
- **Not yet known:** an assigned facility identity has not heard of keeps
  working. These are assignments made before this check, or while the first
  events are still arriving. Withholding them would sign staff out of a
  working branch because a message is late, and every service still checks
  its own records.
3. Care relationship. Is the user part of the care team for this patient, or
   does the action carry a break glass justification.

### Care relationship (built in the clinical service)

Reading a patient's consultations, a consultation's notes, triage or orders,
and starting a consultation, need the user to be in the patient's care team
at the facility they work at (`CareAccess`). The team is:

- **every clinician there while the patient is attending**: a queue ticket
  waiting, called or in the room, or closed in the last twelve hours. The
  clinical service keeps the tickets' status from `selam.queue`
  (identifiers only);
- **every clinician there while the patient is admitted**, or for twelve
  hours after discharge, from the admission service's `selam.admission`
  events (`docs/admission.md`);
- **the doctor of a consultation** that is open or started in the last
  thirty days;
- **whoever triaged the patient, or wrote in one of their consultations**, in
  the last thirty days.

Anyone else is refused with `CARE_RELATIONSHIP_REQUIRED`, and the refusal is
audited. Recording a triage is not gated: it is often the first contact, in
an emergency, and shows nothing earlier. The inpatient team is the whole
facility's clinical staff while the patient is admitted; narrowing it to the
ward is not built.

One exception: the doctor who leads an active treatment plan can open that plan,
and nothing else, while the patient is not attending (`treatment-plans.md`).

### Break glass

`POST /api/v1/care-access/patients/{id}/break-glass` with a reason of at least
twenty characters opens the record to that user, at that facility, for
**sixty minutes**. It is refused to someone already in the team.

- Every read through it is audited as `BREAK_GLASS_READ` with `breakGlass`
  true; the opening itself as `BREAK_GLASS_OPEN`.
- `BreakGlassOpened` v1 on `selam.access` carries who, which patient, where and
  until when, and **not the reason**, which may hold clinical detail.
- The record is kept as written: a database trigger refuses deletion and any
  change but the one review.
- A **medical director** (`MEDICAL_DIRECTOR`, permission `access.review`)
  reviews it as appropriate or not; "not appropriate" needs a note; nobody
  reviews their own. The workstation's **Emergency access reviews** screen
  lists the waiting ones, oldest first.
- **Not built:** a message to the medical director. The notification service
  does not exist yet; the review screen is where they see new openings. The
  one-working-day review is a rule for people, not enforced by the system.

Break glass never opens another facility: the facility check comes first, and
the old token claim that would have widened it is no longer honoured.

## Data protection

TLS for every hop, encryption at rest for databases, object storage and
backups, Argon2id for password hashing, secrets in a managed secret store and
never in configuration files, least privilege database roles per service, and
separate credentials per service even when databases share a cluster.

## Audit

The audit service records user, organisation, facility, action, resource type
and identifier, timestamp, source application and device, correlation
identifier, whether the action succeeded, was denied or failed, and before and
after values where they matter. Audit rows are append only: update and delete
are rewritten to do nothing, and the service's database role should hold only
insert and select on the audit tables.

Every service writes its audit rows to its own outbox, in the same database as
the change, so a row is never lost when Kafka is down and a request never waits
on the broker. Refused attempts are recorded too. See `docs/audit-service.md`.

## Events

Events never carry passwords, tokens or unnecessary clinical detail. They carry
identifiers and the minimum a consumer needs. Schemas are validated and
versioned, and a dead letter topic holds what cannot be processed.

`StaffChanged` on `selam.staff` carries a user's name, roles, facilities and
status, and nothing about how they sign in. The appointment service uses it
to know who is a doctor where. The live queue stream carries only a clinic
identifier. Screens fetch the board again through the access-checked API, so
no patient name travels on the stream or reaches a screen that could not
otherwise read it. See `docs/appointments.md`.

## Before production in Ethiopia

Legal and regulatory review covering personal data protection, medical
confidentiality, electronic records and signatures, health sector reporting,
data hosting, retention, payment processing, and medical device and pharmacy
regulation. The architecture supports these requirements, it does not by itself
satisfy them.
