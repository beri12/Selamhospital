# Mobile applications

Flutter only, in a melos workspace under `mobile/`. Two shared packages and the
applications built on them. Every application talks to the gateway, the same
entry point the web workstation uses, so every request meets the same
authentication, permission, facility and care-team checks in the services.

## Applications

| Application | For | State |
| --- | --- | --- |
| `selam_staff` | every role | **Working against the real services**: one sign-in opens the areas the person's permissions allow. It holds the nurse and doctor screens below and adds the queue, appointments, laboratory, radiology, pharmacy, stock, billing, prices, beds, patients and branches. Tested against the running stack as thirteen demo users. |
| `selam_nurse` | ward nurses | **Working against the real services**: sign-in with the authenticator code, the nursing station, observations, the medication administration record, offline doses, the controlled-drug witness. Tested against the running stack. |
| `selam_doctor` | doctors on the ward | **Working against the real services**: sign-in, the inpatients with their scores and a count of those needing review, the chart's observations and the medicines nurses gave, and charting observations. Tested against the running stack. |
| `selam_patient` | patients and guardians | Screens and rules only. It calls `/mobile/v1/home-summary` on the mobile backend for frontends, which has never run (see below). |
| `selam_manage` | branch and group managers | Screens only, no backend. |

An earlier combined application, `selam_clinician`, was retired in December
2026 once these two replaced it. Its medication screen posted to a route no
service served (`/mobile/v1/mar/{dose}/administer`) and checked wristband and
product barcodes the services do not hold; git history keeps it. `selam_staff` is not that
application: it posts only to routes the services serve.

The brief asks for patient, doctor and nurse applications. A nurse and a doctor
need different things from the same ward: a nurse gives and witnesses
medicines and records observations; a doctor reads the chart and the scores and
orders from the workstation. Separate applications keep a doctor's phone free of
a give button it could never use, and let each be released on its own.

## Packages

```
mobile/
  packages/
    selam_core/   sign-in and session, API client, ward API and models, outbox, clinical rules
    selam_ui/     theme, fonts, the widgets that carry a clinical meaning, ward widgets
  apps/
    selam_staff/  selam_nurse/  selam_doctor/  selam_patient/  selam_manage/
```

`selam_core` holds the calls and models; `selam_ui` the pieces both ward
applications show (`SelamSignInScreen`, `ObservationForm`, `RiskChip`,
`ObservationTile`, `MarOrderHeader`, `administrationSentence`, `SelamNotice`). They show what the clinical service returned. No
application scores an observation or decides whether a dose may be given.

## Sign-in and session

`AuthApi` calls the identity service's `/api/v1/auth` endpoints:

- `MFA_REQUIRED` asks for the six digit code; `PASSWORD_CHANGE_REQUIRED` for a
  new password on first use. Other refusals are shown in the service's words.
- An account still in its authenticator grace period sees the date by which it
  must set one up. An account that may only set one up is told to do so at a
  workstation; the applications do not enrol authenticators.
- Tokens are kept in the Keychain or Android Keystore (`flutter_secure_storage`),
  never in a plain file. The organisation code is remembered across sign-outs,
  nothing else.
- An expired access token is refreshed once before it is sent. Two calls that
  find it expired share one refresh, because each refresh token works once and
  a second use revokes the session. If the refresh is refused the session ends
  on the phone and the sign-in screen returns.
- Signing out ends the session on the server and forgets it here, whatever the
  server answered.

## The doctor application

`selam_doctor` lists the admitted patients at the signed-in facility, highest
score first as the clinical service orders them, and says how many have a score
that asks for a doctor now (low-medium, medium or high); a switch shows only
those. The chart shows seven days of observations and, for each active order,
what nurses gave, who witnessed it and what was entered in error. A doctor with
`observation.record` may chart a set of observations, sent live and scored by
the service. There is no give or witness button: orders are changed at the
workstation, and the clinical service refuses a dose from anyone without
`medication.administer` whatever an application sends. An account with none of
`encounter.document`, `observation.record` or `medication.administer` is told it
cannot read the ward, rather than shown an empty one. It queues nothing.

## The staff application

`selam_staff` shows an area to people holding one of its permissions
(`lib/sections.dart`), and opens on the first one they hold. Up to five areas
sit in the bottom bar, or four and the rest under More. Messages and Tasks are
always on the bar, with a count of what waits. The services check every call
again.

| Area | Permission | On the phone | At the workstation |
| --- | --- | --- | --- |
| Messages | every member of staff | read, write, start a conversation or a group, name a patient | |
| Tasks | every member of staff | give, take, finish, hand over, cancel, see the history | |
| Ward | `medication.administer` | the whole nurse application | |
| Inpatients | `encounter.document` or `observation.record` | the whole doctor application | orders |
| Queue | `queue.manage`, `queue.call` or `triage.record` | call, call next, in the room, finished, left | triage |
| Appointments | `appointment.manage` or `queue.manage` | today's list, check-in | booking |
| Laboratory | `lab.collect`, `lab.process` or `lab.verify` | collect after the identity check, record why not, receive by barcode, record a critical call, verify | entering results, printing labels |
| Radiology | `imaging.perform` or `imaging.report` | arrived, start, finished, read signed reports | booking, contrast, reporting |
| Pharmacy | `pharmacy.dispense` | verify or reject each medicine | dispensing |
| Stock | `stock.manage` or `pharmacy.dispense` | batches, expiry, recalls | receipts, counts |
| Billing | `billing.collect` or `billing.invoice` | invoices, the cashier's own drawer | payments |
| Prices | `tariff.manage` or `billing.approve` | approve or reject someone else's draft | drafting |
| Plans | `encounter.sign` | the active plans you lead, start one, review, change and close it | |
| Beds | `admission.manage`, `admission.request` or `ward.manage` | free beds, who is waiting, mark a bed cleaned | admission, moves, discharge |
| Patients | `patient.read` | search, add to a queue | registration |
| Branches | `facility.manage` | the list | changes |

A role with no other area (auditor, human resources) has messages and tasks
only. A patient's or guardian's account is told it has no work here. Everything outside the ward is sent live and never queued: a call,
a verification or an approval sent later could act on work that has changed.

### Treatment plans on the phone

They are the workstation's own (`docs/treatment-plans.md`), under the same rules.

- A doctor opens the plans they lead from **Plans**. Anyone who may read plans
  opens a patient's plans from **Patients**, or from **Plans** at the top of a
  ward chart. The separate nurse and doctor apps do not show them.
- Nurses add progress and mark a step done. Doctors of the care team do the
  rest, and only the doctor leading a plan completes or stops it.
- Outside the care team, the same emergency access as at a workstation is
  offered, with a written reason that a medical director reviews.
- Nothing is queued. When no answer comes, the form keeps what was typed and
  says to look at the plan before sending again.

### Messages and tasks on the phone

They are the workstation's own (`docs/messages-tasks.md`), under the same rules.

- An open conversation asks for new messages every five seconds, and the counts
  on the bar every twenty. This happens only while the app is in front.
  **Nothing reaches a locked phone or another app**: there are no push
  notifications.
- Nothing is queued. When a send gets no answer, the conversation is read
  again: if the message arrived the field is cleared, and if not the text stays
  and the person is asked to check before sending again.
- When the signed-in person changes, conversations, tasks and counts are
  forgotten and open pages close, because ward phones are shared. Messages are
  never written to the phone's storage.
- Due times are typed as the branch's time and shown in the phone's. A phone set
  to another time zone shows them shifted.
- A patient's name links nowhere yet; the record opens at the workstation.

The separate nurse and doctor applications do not have them.

## Offline doses

A dose that is not a controlled medicine goes to the outbox first:

```
Give -> outbox entry (idempotency key made when the sheet opened) -> drain -> POST /api/v1/nursing/patients/{id}/administrations
```

- The outbox is kept encrypted in the Keychain or Keystore
  (`SecureOutboxStore`). A ward phone holds a handful of doses, not a database.
- It drains after each dose, every thirty seconds and on pull to refresh, in
  order, and stops at the first entry the network cannot carry.
- The key is in the body. The clinical service answers a repeat of the same key
  with the record it already made, so a send whose answer was lost records one
  dose, not two.
- Being signed out, a 429 or a 5xx is not a refusal: the entry waits.
- A refusal on the merits (an inactive order, a missing allergy override, a
  second dose within the hour without a reason) is **not sent again**. It stays
  on the patient's chart, in the service's words, until a nurse marks it dealt
  with: the server recorded nothing, so the dose is recorded again if it was
  given. Entries that do not depend on it still go.
- A second dose within the hour asks for a reason even when the first is still
  on the phone.
- A nurse cannot sign out while their doses are waiting to send.
- Each entry keeps who recorded it and is sent only while that person is signed
  in. If a session expires and a colleague signs in on the same phone, the dose
  waits for its own nurse; it is never recorded under the colleague's name.

Not queued, on purpose:

- **Controlled medicines.** The witness must confirm the dose the server
  recorded, within an hour, so the dose is recorded live or not at all.
- **Observations.** The clinical service scores them; the nurse acts on the
  score it returns, so the form waits for it rather than queueing a score
  nobody has seen.

## The controlled-drug witness

The second nurse signs in on the same phone, as themselves, in the witness
sheet. That session (`AuthApi.borrow`) is held in memory for the one witness
call and ended on the server at once; the nurse who gave the dose stays signed
in. The clinical service refuses the giver as their own witness (`OWN_DOSE`),
a witness after an hour, and anyone without `medication.administer`. The
borrowed access token is never stored; like every access token it lapses
within fifteen minutes of issue.

## Accessibility and the ward

Text scale is clamped between 1.0 and 2.0. Touch targets are 48 dp; buttons
are full width. Long status chips wrap inside the pill rather than running off
a narrow phone. Chips carry their meaning in an icon and words as well as
colour, and announce "Early warning score, 12 · High: emergency response" to a
screen reader. Notices the nurse must read are live regions.

Fonts ship inside `selam_ui` (Inter, Space Grotesk, Noto Sans Ethiopic, under
the SIL Open Font License) and are referenced as `packages/selam_ui/<Family>`.
`SelamTheme.ethiopic` switches every text style to Noto Sans Ethiopic, with a
taller line for Ge'ez.

## The backend for frontends

`backend/mobile-bff-service` exists with one endpoint, `/mobile/v1/home-summary`
for the patient application. Docker Compose has it, and the gateway sends
`/mobile/v1/**` to it, but the browser-test stack does not start it. It has
never been started here, and the routes it calls
(`/api/v1/appointments/next`, `/api/v1/lab/patients/{id}/released`,
`/api/v1/billing/patients/{id}/outstanding`) have not been checked against the
services. The ward applications do not use it: the two calls a ward screen
needs (the inpatients, then their names) already exist and are tested. It
becomes worth running when a screen needs several services at once.

## Running it

Flutter 3.47 or newer (3.50 in CI). In this SDK the Material and Cupertino
widgets come from the `material_ui` and `cupertino_ui` packages on pub.dev.

```
cd mobile && melos bootstrap
melos run analyze
melos run test
```

The ward applications take the gateway's address when they are built:

```
cd mobile/apps/selam_nurse
flutter run --dart-define=SELAM_GATEWAY=https://gateway.example.hospital
flutter build web --release --no-web-resources-cdn --dart-define=SELAM_GATEWAY=
```

`--no-web-resources-cdn` bundles the renderer instead of fetching it from
Google's CDN, which a hospital network may block. With an empty
`SELAM_GATEWAY` the web build calls the gateway on its own origin, behind a
reverse proxy.

Android and iOS projects are generated for `selam_staff`, `selam_nurse` and
`selam_doctor`. The staff application's debug APK has been built with Android
SDK 36. It has not been started on an emulator or a phone here, and no iOS
build has been run: the build environment has neither.

### Contract tests against the running stack

The staff, nurse and doctor applications each have a test that drives its real services through the
gateway. The nurse's: sign-in, the station, a scored observation, a dose
through the outbox and its replay, a refusal held for a person, and a witnessed
controlled dose. The doctor's: the inpatients and names, the medicines a nurse
gave, a scored observation, and the services' 403 when a doctor tries to give a
dose. The staff application's: every demo role signs in, gets its own areas, and
is allowed everything those areas load.
They are skipped unless a gateway is named. They use the organisation the
browser tests' global set-up builds:

```
cd frontend && ./e2e/stack.sh up
E2E_CHROMIUM=/opt/pw-browsers/chromium npx playwright test w06 --trace off
cd ../mobile/apps/selam_nurse    # or selam_doctor, selam_staff; one at a time
SELAM_GATEWAY=http://localhost:8080 flutter test test/contract
```
