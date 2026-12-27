# Selam HMS: architecture assessment, gap analysis and roadmap

Date: 19 December 2026
Scope: the whole repository at commit `b166408`, measured against the enterprise
HMS brief (Angular web, Flutter mobile, Spring Boot microservices, Kafka,
PostgreSQL per service).

Every statement marked **verified** was checked by building, running or testing
the code in this session. Everything else is read from the source.

---

## 0. Summary

The repository is a well-reasoned design with careful domain code in a few
places, but it had never run. The backend did not compile. Once it compiled, no
service could start. The gateway would have refused every sign-in and could not
route to four of its services. The README described paths as "implemented end to
end" that had never been executed.

The domain thinking is good and is kept: database per service, transactional
outbox, append-only audit, explicit duplicate handling, signed clinical records,
safety-checked prescribing, idempotent payments, the offline-authority decision,
and the rule that AI drafts and a clinician decides.

This session made the platform real at its foundation:

| | Before | After (verified) |
|---|---|---|
| Backend compiles | No | Yes |
| Services that boot against PostgreSQL | 0 of 12 | 12 of 12 |
| Tests run by `mvn verify` | 22 unit, integration tests never run | 122, all passing |
| Identity service | schema only | sign-in, tokens, MFA, lockout, sessions, user administration |
| Gateway accepts sign-in | No | Yes |
| Gateway routes that can match | 9 of 13 | 13 of 13 |
| Facility isolation proven over HTTP | No | Yes |

The brief describes several years of work for a team. Phase 1 alone is roughly
fourteen bounded contexts. The rest of this document says what exists, what is
missing, and the order to build it in.

---

## 1. Existing architecture

```
Angular workstation  ─┐
Flutter (3 apps)      ├─> Spring Cloud Gateway ─> domain services ─> PostgreSQL (one DB each)
Electron shell       ─┘          │                      │
                                 │                      └─> outbox ─> Kafka ─> consumers
                          identity JWKS                  (audit, notification, analytics)
```

- **Backend**: Maven multi-module, Spring Boot 3.3, Java 21. A `common` library
  provides the response envelope, error mapping, tenant context, outbox, audit
  aspect and security configuration.
- **Services present**: identity, patient, appointment, clinical, laboratory,
  pharmacy, billing, admission, insurance, notification, audit, mobile BFF,
  gateway.
- **Data**: one PostgreSQL database per service, created by
  `infra/sql/01-create-databases.sql`; Flyway migrations per service.
- **Events**: transactional outbox polled every two seconds into Kafka topics
  `selam.<aggregate>`. Two event schemas exist under `contracts/events`.
- **Clients**: Angular 18 standalone components; Flutter melos workspace with
  `selam_patient`, `selam_clinician` (doctor and nurse together) and
  `selam_manage`, sharing `selam_core` and `selam_ui`; an Electron shell.
- **AI**: FastAPI service with note drafting, bed and stock forecasting, and an
  explicit refusal route for prescribing.
- **Infrastructure**: Docker Compose for local development, two Kubernetes
  manifests, Prometheus alert rules, a GitHub Actions pipeline.

## 2. Technology stack assessment

| Brief requires | Repository | Assessment |
|---|---|---|
| Angular, TypeScript, Material, RxJS | Angular 18, Material and Tailwind declared | Matches. **No `angular.json` or `tsconfig`**, so it cannot build. |
| NgRx where justified | Signals only | Acceptable. Signals cover current needs; add NgRx only for shared cross-feature state. |
| Flutter, Riverpod, GoRouter, Dio | Present in pubspecs | Matches. Drift for local storage, secure storage present. |
| Three mobile apps: patient, doctor, nurse | patient, clinician (doctor and nurse), manage | **Differs.** See section 6. |
| No React Native | None | Matches. |
| Java 21, Spring Boot 3.x | Java 21, Boot 3.3.4 | Matches. Boot 3.3 reached end of open-source support in mid 2025; plan an upgrade to a supported 3.x line. |
| Spring Cloud Gateway, Config, OpenFeign, discovery | Gateway only | Config server and discovery absent. Not needed yet: environment configuration and Kubernetes DNS cover it. Add a config server only when per-hospital configuration outgrows environment variables. |
| Flyway, Hibernate, OpenAPI | Present | Matches. One hand-written OpenAPI file; springdoc generates the rest at runtime. |
| PostgreSQL, Redis, Kafka, S3 | All in compose | Matches. Redis is used by the gateway rate limiter only. |
| Prometheus, Grafana, OpenTelemetry | Actuator, Prometheus endpoint, alert rules | No Grafana dashboards, no OpenTelemetry exporter configured. |
| Python FastAPI for AI | Present | Matches. |
| Identity | Keycloak referenced, **no realm, never wired** | Replaced by the identity service as token issuer. See ADR 0004. |

## 3. Microservice boundary assessment

The brief lists about forty services. Creating forty empty services would be
worse than having none. The existing boundaries are sound and cover more than
one brief entry each:

| Existing service | Covers brief services | Verdict |
|---|---|---|
| identity | identity | Keep. Implemented this session. |
| organization | organization, facility, service catalogue, tariffs | **Built 19 December 2026.** Profile, hospitals and branches, departments, rooms and counters, billable services, and approved prices. Identity still creates the organisation itself. |
| patient | patient, consent (part), document (metadata, later) | Keep. |
| appointment | appointment, reception, queue | **Built 19 December 2026.** Clinic sessions, slots, booking, check-in, triage-ordered queue with a live stream. See `docs/appointments.md`. |
| clinical | clinical-encounter, emr, triage, diagnosis, prescription (order side) | Keep as one service for now. Triage and EMR share the encounter aggregate; splitting them now would force distributed transactions for a single consultation. Revisit when the EMR grows document and versioning features. |
| laboratory | laboratory; analyzer integration later | Keep. |
| pharmacy | pharmacy, dispensing | Keep. |
| billing | billing, payment, revenue integrity | Keep. Invoices, payments and shifts over HTTP (`docs/billing.md`). Split payment out only when a second provider adapter makes the boundary clear. |
| admission | admission, bed management | Built: wards, beds, admission to discharge. |
| insurance | insurance | Keep. Schema only. |
| notification | notification | Keep. Schema only. |
| audit | audit | Keep. Consumer and search API written and tested with Kafka (`docs/audit-service.md`). |
| mobile BFF | (not in the brief) | Keep. Screen-shaped aggregation for Flutter is the right pattern. It currently pulls in JPA from `common` without a database and will not start; `common` must be split so a service without a database can use it. |

Not yet present and not needed until their phase: radiology and PACS, nursing
handover, surgery, CSSD, inventory and procurement,
HR, telemedicine, remote monitoring, referral, document, reporting and
analytics, interoperability, offline sync (a client and node concern first, a
service later).

**Shared library risk.** `common` holds security, tenancy, outbox, audit and
error mapping, which is appropriate infrastructure. It must stay free of
business logic, and it should be split into `platform-web` and
`platform-persistence` so that the gateway-adjacent services can use the first
without the second.

## 4. Database assessment

Strengths: UUID keys, `organization_id` on every row, facility scoping, check
constraints on every status, partial indexes for the hot paths (unpublished
outbox, active queue, MRN uniqueness), `NUMERIC(19,4)` for money, optimistic
locking on aggregates, append-only audit enforced by rules.

Defects found and fixed this session (all verified by a test that failed first):

1. The outbox payload was bound as `varchar` into `jsonb`. No service could
   record an event.
2. Patient duplicate search failed on PostgreSQL with an untyped null, so every
   registration errored.
3. Duplicate search compared a normalised phone against the raw column and
   could never match. V2 adds `phone_normalized`.
4. Audit V1 declared a primary key that PostgreSQL rejects on a partitioned
   table. It could never have been applied anywhere, so it was corrected in
   place; a default partition now catches rows outside the yearly ranges.
5. Billing mapped `CHAR(3)` currency as `varchar`. Hibernate validation refused
   to start.
6. Audit had no outbox or processed-event table.

Remaining concerns:

- Audit partitions exist for 2026 and 2027 only. The default partition prevents
  failures, but a job that creates next year's partition is needed before
  2028.
- `patient_identifiers` uniqueness for MASTER and national identifiers is global
  across organisations. Two organisations registering the same national
  identifier will collide. This needs an organisation-scoped index (a new
  migration) once multi-organisation tenancy is in use.
- No row-level security. Isolation relies on every query filtering by
  organisation, which the tests now prove for the patient service. PostgreSQL
  row-level security per service is a worthwhile second line for Phase 6.
- Backups: no automation or restore test exists.

## 5. Angular frontend assessment

**Since the assessment (21 December 2026):** the workstation runs on Angular
22, which clears the security advisories against Angular 18 and 19. Unit tests
run on Vitest instead of Karma, which is no longer maintained. Material, the CDK
and animations were declared but never used, and were removed. The findings
below describe the code as it was measured.

- **Does not build**: no `angular.json`, `tsconfig.json`, or lockfile, while
  CI runs `npm ci`.
- **Sign-in button does nothing.** There is no authentication flow; the
  `AuthService` holds a session that nothing populates.
- **Queue board renders hardcoded patient names**, which the brief forbids and
  which would show fabricated patients in production. It must read the
  appointment service's queue API, which does not exist yet. *Fixed: the board
  now reads the appointment service's queue and its live stream.*
- Consultation screen has no API calls.
- Good foundations: role guard, interceptor with correlation and idempotency
  keys, an offline write queue that replays with the original key, an idle
  lock for shared workstations, a design-token Tailwind config.
- Missing: global layout with role navigation, token refresh, error and empty
  states per feature, i18n (Amharic, Afaan Oromo, Tigrinya), Ethiopian calendar
  display, accessibility checks, component tests.

**Fixed this session:** the workspace now builds (`angular.json`, TypeScript
configs, lockfile, unit tests). Sign-in calls the identity service, with the
six-digit code step and the forced first password change. The bearer token is
added to platform calls. An expired token is refreshed once, and concurrent
calls share that refresh. A reload restores the session, and the idle lock
ends the server session. The rail shows only the modules a user's roles open.
The invented queue patients, the invented AI draft and the buttons with no
action were removed; those screens now say what is not available yet. Checked
in headless Chromium against a running identity service: sign-in, first
password change, reload, sign-out, and the guard after sign-out. The code step
is covered by unit tests only.

## 6. Flutter mobile architecture plan

Current state: a melos workspace with shared `selam_core` (API client, session,
outbox, NEWS score, result presentation) and `selam_ui` (theme and
clinical widgets), and three apps. Since December 2026 every package analyzes
clean (`--fatal-infos --fatal-warnings`) and its tests pass on Flutter 3.50.3.
The first real build found four faults that had never run: a `CardTheme` type
error, font files declared but missing, an intl version conflict, and an
Ethiopic text theme that left Amharic in Inter, which has no Ge'ez glyphs.
Those are fixed and the fonts now ship in `selam_ui`.

`selam_nurse` is the first application that works against the real services:
sign-in with the authenticator code and first-use password change, token
refresh, the nursing station, scored observations, the medication record with
offline doses through an encrypted outbox, and the controlled-drug witness
signed in on the same phone. Its contract test passes against the running
stack through the gateway, and its web build was driven in Chromium against
the same stack. Building it fixed three faults in the shared core that had
never run: every successful response with no data was treated as a failure,
a dose the server refused was sent again every two minutes until the whole
queue stopped, and the session store could never refresh a token. `selam_doctor`
reads the same ward (the inpatients, a count of those whose score asks for a
doctor, the chart and what nurses gave) and charts observations; its contract
test also passes against the stack. `selam_clinician`, which they replace, was
retired at the owner's request. The ward
applications call the gateway directly; the mobile BFF has never run
(`docs/mobile.md`). No Android or iOS build has been run: there is no Android
SDK or Xcode in the build environment.

The brief asks for patient, doctor and nurse applications. The repository has
one clinician app for both doctors and nurses, plus a management app. Proposed
target, reached without throwing work away:

```
mobile/
  packages/
    selam_core/          networking (Dio), session, secure storage, outbox, sync   (exists)
    selam_ui/            Material 3 design system, clinical widgets               (exists)
    selam_auth/          sign-in, MFA, password change, token refresh, biometric unlock   (new)
    selam_l10n/          ARB files for en, am, om, ti; Ethiopian calendar formatting      (new)
    selam_notifications/ FCM registration, notification routing, no PHI in payloads        (new)
    selam_scanning/      mobile_scanner wrapper for patient wristbands and medicine barcodes (new)
    selam_clinical/      shared doctor and nurse features: patient list, timeline, vitals, alerts (from selam_clinician)
  apps/
    selam_patient/       patient app (exists)
    selam_doctor/        doctor app: appointments, consultation, orders, results, telemedicine (new, from selam_clinician)
    selam_nurse/         nurse app: ward, beds, MAR, observations, handover, offline rounds   (new, from selam_clinician)
    selam_manage/        management app (exists; outside the brief, keep or retire — owner's decision)
```

Rules: apps hold screens and navigation only; every clinical rule stays in
`selam_core` (already enforced by a CI grep); all apps reach the platform
through the mobile BFF; offline writes go through the outbox with idempotency
keys; offline prescribing, dispensing, payment settlement and clinical approval
are refused in the client and the server.

## 7. Security assessment

Fixed this session (verified):

- No identity provider was wired; nothing could sign in. The identity service
  now issues RS256 tokens with JWKS, Argon2id passwords, lockout, TOTP,
  refresh rotation with reuse detection, session revocation, forced first
  password change, and rank and facility rules against privilege escalation.
- Identity accepted any facility identifier an administrator typed, and kept
  closed facilities in tokens. It now keeps a copy of the organisation's
  facilities from `selam.facility`, grants only known, open ones, and leaves
  closed ones out of tokens (`docs/security.md`, Authorisation).
- `TenantFilter` never ran inside the security chain, so the tenant context
  would have been empty on every request.
- Roles in the token were never mapped to authorities, so every role check
  would have denied.
- A permission denial returned HTTP 500 rather than 403.
- Gateway: no security configuration; sign-in would have been rejected at the
  edge. All anonymous traffic shared one rate-limit bucket, so one flood would
  have blocked sign-in everywhere.
- A Kafka outage could block every audited request for 60 seconds, and audit
  rows were dropped when it failed. Audit now goes through each service's
  outbox: nothing is lost and no request waits on the broker.
- The audit aspect recorded a method's first argument as the resource id. For
  patient registration and encounter start that argument is the whole request,
  so the patient's name, phone and identifiers were copied into the audit
  trail. Only identifiers are recorded now, or the id of what was created.

Open items, in priority order:

1. ~~MFA is optional.~~ *Done*: required for clinical, financial and
   administrative roles after a seven-day grace period (`docs/security.md`).
2. ~~Care-relationship checks and break-glass.~~ *Done* in the clinical
   service; the medical director is not yet notified (no notification
   service). Inpatients are in the care team while admitted.
3. **Cross-branch search** returns organisation-wide results to any
   authenticated user. It should apply the consent flag and role.
4. Access tokens remain valid up to 15 minutes after logout or suspension. That
   is the accepted cost of stateless tokens; reduce the lifetime or add a
   revocation list if it proves too long.
5. Self-service password recovery needs the notification service (SMS or
   email). Administrators can reset passwords today.
6. Signing-key rotation: one key at a time. JWKS can already publish several;
   rotation procedure to be written.
7. Requests refused by `@PreAuthorize` before any audited method runs are not
   in the audit trail. A security-layer handler should record them.
8. No legal or regulatory review has been done. Nothing here should be read as
   compliance with Ethiopian law, GDPR or any other regime.

## 8. Integration assessment

| Integration | State |
|---|---|
| Telebirr | Adapter returns `UNAVAILABLE` when unconfigured and throws if configured. Correct boundary, no client. Needs merchant credentials and the provider's specification. |
| CBE Birr, POS, bank | Not started. |
| HL7, FHIR, ASTM analysers | Laboratory analysers can send results by HL7 v2 and ASTM; a technician accepts them (`docs/laboratory.md`). Tested with a simulator only. FHIR, sending orders to analysers and quality control are not started. |
| DICOM, PACS | Not started. |
| SMS, email, push | Notification schema only. MailHog in compose for local email. |
| National health information exchange | Not started. No endpoint or specification is assumed. |
| AI providers | AI service has drafting and forecasting with guardrails; no provider key handling reviewed yet. |

None of these is claimed to work. Each needs credentials, a specification or a
test environment from the provider.

## 9. Gap analysis against Phase 1

| Phase 1 capability | Backend | API | Angular | Tests | Status |
|---|---|---|---|---|---|
| Identity and access | Done | Done | Sign-in done | 29 + 7 web | **Done (backend)**; facility assignments checked against the organisation |
| Organisation, facilities, catalogue, tariffs | Done | Done | Done | 8 unit, 3 HTTP | **Done**; billing prices from its approved tariffs |
| Patient registration, MRN, duplicates | Done | Done | Done, verified in browser | 12, browser workflow 1 | **Working**; search finds a patient by whole MRN |
| Patient card and barcode | Done | Done | Done | 5 unit, 4 HTTP, 2 Kafka, 5 web, browser check | **Done**; see `docs/patient-card.md`. MRNs carry the facility code |
| Appointments and reception queue | Done | Done | Done | 4 unit, 7 HTTP, 2 Kafka, 4 board web | **Done**; see `docs/appointments.md`. Reminders and cross-instance live fan-out not yet |
| Triage | Done | Done | Done | 4 HTTP, 1 Kafka, queue rules, 3 web | **Done**; see `docs/triage.md`. Level is the nurse's; adult bands only; facility scale not configured |
| Doctor consultation, basic EMR | Done | Done | Done | 6 HTTP, 7 web, browser check | **Done**; see `docs/consultation.md`. Codes checked for shape only; no allergy recording yet |
| Basic laboratory | Done | Done | Done | 4 unit, 6 HTTP, 1 Kafka, 6 web, browser check | **Done**; see `docs/laboratory.md`. Charged when ordered. Analyser results by HL7 v2 and ASTM, tested with a simulator only. No label printing yet |
| Pharmacy baseline | Done | Done | Done | 5 unit, 10 HTTP, 1 Kafka, 7 web, browser check | **Done**; see `docs/pharmacy.md`. Charged when verified; dispensed only once paid or deferred. No returns, transfers between stores or ward supply yet |
| Billing and cashier | Done | Done | Done | 5 unit, 7 HTTP, 1 Kafka, 4 web, browser check | **Done**; see `docs/billing.md`. Cash and bank transfer; supervisor deferral releases medicines; Telebirr not connected; no refunds, credit notes, discounts, insurance or journal posting yet |
| Audit consumer and search | Done | Done | Missing | 2 Kafka, 5 aspect | **Done (backend)**; no screen yet |

## 10. Prioritised roadmap

The brief's six phases stand. Inside Phase 1 the order is set by dependency:
nothing clinical can be used until people can sign in, and nothing can be
booked or billed until facilities and tariffs have an owner.

**Phase 1, in order**

1. Identity service. *Done.*
2. Angular builds, signs in, refreshes tokens, shows role navigation. *Done.*
3. Organisation service: hospitals, branches, departments, rooms, service
   catalogue and tariffs, with facility switching in the workstation. *Done.*
   Identity checks assignments against its facilities. *Done.*
4. Audit consumer, with audit moved onto the outbox. *Done.*
5. Patient card: printable card, both barcodes carrying the master identifier
   with a check character, and scan-to-open in
   Angular. *Done.* MRNs now carry the facility code (`BOLE-000001`).
6. Appointment and reception: schedules, slots, booking, check-in, queue API
   with live updates; replace the hardcoded queue board. *Done.*
7. Triage over HTTP, with the queue following it. *Done.* Consultation over
   HTTP, with integration tests; encounter linked to the ticket, appointment
   and triage, signed by its doctor, addenda after. *Done.*
8. Laboratory over HTTP: order from consultation, collect, result, verify,
   doctor review. *Done.*
9. Pharmacy API: verify prescription, dispense from batch, deduct stock. *Done.*
10. Billing API: charge capture from completed orders, itemised invoice,
    split payment, receipt, cashier shift and reconciliation. *Done.*
11. End-to-end tests for brief workflows 1, 2, 3, 4, 5, 6, 7 and 13. *Done*; see
    `docs/e2e-tests.md`.
12. Payment before dispensing (workflow 3): medicines charged at verification,
    released by payment in full or a supervisor's recorded deferral. *Done.*

**Phase 2, started**

13. MFA enforcement with a grace period and enrolment-only tokens. *Done.*
14. Care relationship and break-glass with medical director review. *Done.*
15. Admission, wards and beds: request, admit, transfer, signed discharge
    summary, financial clearance, discharge (`docs/admission.md`). *Done*;
    bed days are not billed yet.
16. Nursing observations with an early warning score, and the medication
    administration record with allergy, repeat-dose and witness checks
    (`docs/nursing.md`). *Done*; the score needs the facility's clinical
    sign-off, and there is no ward stock.

**Phases 2 to 6** follow the brief's grouping. Two adjustments:

- Bring the **Flutter split** (section 6) forward to the start of Phase 2, since
  the nurse app's offline round depends on admission and MAR.
- Move **MFA enforcement, break-glass and care-relationship checks** into
  Phase 2, alongside the first inpatient clinical data.

## 11. What was verified in this session

Tests now run by `mvn verify` (unit tests by surefire, `*IT` by failsafe against
PostgreSQL 16 in Testcontainers):

- identity: 14 unit, 15 HTTP integration (MFA enforcement included), 1 facility events with Kafka
- organisation: 8 tariff rule, 3 HTTP integration
- patient: 7 unit, 4 registration integration, 7 HTTP access integration, 4 card integration, 2 facility events with Kafka
- gateway: 34 routing and edge security
- appointment: 4 slot planner, 7 HTTP integration (booking, rules, concurrency, live stream, facility isolation, triage events), 3 reference and triage events with Kafka
- admission: 3 HTTP integration (admission to discharge, duplicates and a race for one bed, refusals and database guards)
- clinical: 11 early warning score, 4 triage, 6 consultation, 3 nursing and 4 care-access HTTP integration (care team, break-glass and review, queue attendance and inpatient stay events; recording, versions, signing, database guards, facility isolation, orders checked against the laboratory catalogue and the formulary, allergy check by drug class)
- laboratory: 4 rule tests (ranges, flags, overlaps, barcodes), 6 HTTP integration (catalogue, workflow, critical values, amendments, refusals, isolation and database guards), 1 order consumer with Kafka
- pharmacy: 5 rule tests (first expiring first, unusable stock, prescription state), 10 HTTP integration (formulary, stock, dispensing, controlled medicines, rejection, patient checks, isolation, ledger guards, payment before dispensing, deferral), 1 prescription consumer with Kafka
- Angular: 64 unit tests (Vitest), including the nursing station and ward chart, the bed board, the inpatient stay, the cashier counter, the pharmacy counter and prescriptions panel, the laboratory worklist and consultation panel, the consultation, the triage form, the queue board, the live stream client and the offline rule for live-only writes
- audit: 2 end-to-end integration with Kafka and PostgreSQL in Testcontainers
- common: 5 audit aspect
- billing: 5 rule tests (tariff choice, totals, change, expected cash, numbers), 7 HTTP integration (charges, issuing, split payment, unpriced charges, frozen lines, payment rules and idempotency, shift reconciliation, access, payment clearance and deferral), 1 tariff and charge consumer with Kafka
- every data-owning service: one boot test that applies all migrations and
  validates the entity mappings

Run by Playwright against the whole stack (`docs/e2e-tests.md`):

- ten browser tests: brief workflows 1, 2, 3 (two), 4, 5, 6, 7 and 13, with the
  card part of workflow 19, and break-glass; all pass on one stack

Not verified here: Flutter (no SDK in this environment), the AI service, the
Electron shell, the Kubernetes manifests, and any external integration.
