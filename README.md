# Selam Hospital Management System

Enterprise, multi hospital, multi branch hospital management platform for the
Ethiopian market. Microservices on Java Spring Boot, Angular web clients,
Flutter mobile applications, Electron desktop shell, PostgreSQL per service,
Kafka for domain events, hybrid cloud and on premises deployment with offline
capable hospital operation.

The design canvas for every screen in this system is a separate deliverable.
This repository holds the running code, the database migrations, the contracts
and the infrastructure.

## What is in the box

```
selam-hms/
  backend/            Spring Boot services, one Maven module each
    common/           Shared library, no business logic
    gateway/          Spring Cloud Gateway, edge routing and rate limits
    identity-service/ Users, roles, permissions, facility access, sessions
    patient-service/  Patient registry, identifiers, duplicates, merge
    appointment-service/ Schedules, slots, appointments, queue tickets
    clinical-service/ Encounters, notes, diagnoses, vitals, orders
    laboratory-service/ Test catalogue, orders, samples, results, verification
    pharmacy-service/ Medicines, batches, stock, prescriptions, dispensing
    billing-service/  Service catalogue, invoices, payments, ledger
    admission-service/ Admissions, beds, transfers, discharge
    insurance-service/ Payers, eligibility, preauthorisation, claims
    notification-service/ Staff messages and tasks (SMS, email and push: tables only)
    integration-service/ HL7, FHIR, DICOM, payment and analyser adapters
    analytics-service/ Read models and reporting endpoints
    audit-service/    Append only audit trail
    mobile-bff-service/ Screen shaped endpoints for the patient app (never run yet)
  ai-service/         Python FastAPI, drafting and forecasting only
  frontend/           Angular workspace, one app per role area
  mobile/             Flutter workspace: staff, nurse, doctor, patient and
                      manage apps
                      plus the shared selam_core and selam_ui packages
  desktop/            Electron shell that loads the Angular workstation build
  infra/              Docker compose, Kubernetes manifests, SQL bootstrap
  contracts/          OpenAPI documents and Kafka event schemas
  docs/               Architecture, security, offline, deployment notes
```

## Running it locally

On Windows, or against a PostgreSQL server you already run (pgAdmin), follow
`docs/local-setup.md`: one script creates and migrates the databases and
starts every service.

Requirements: Docker and Docker Compose, JDK 21, Maven 3.9, Node 22.22.3 or newer.

```bash
cp .env.example .env
make infra-up          # PostgreSQL, Kafka, Redis, MinIO, MailHog
make backend-build     # mvn -T 1C clean package
make backend-up        # start the services that are implemented
make frontend-dev      # Angular dev server on http://localhost:4200
make mobile-bootstrap  # melos bootstrap across the Flutter workspace
make mobile-patient    # flutter run, patient application
make mobile-nurse      # flutter run, nurse application
make mobile-doctor     # flutter run, doctor application
make mobile-staff      # flutter run, every role in one application
```

Default local ports

| Component | Port |
|---|---|
| Gateway | 8080 |
| Identity | 8081 |
| Organisation | 8094 |
| Audit | 8092 |
| Patient | 8082 |
| Appointment | 8083 |
| Clinical | 8084 |
| Laboratory | 8085 |
| Pharmacy | 8086 |
| Billing | 8087 |
| Admission | 8088 |
| Messages and tasks (notification) | 8091 |
| Mobile BFF | 8093 |
| AI service | 8000 |
| PostgreSQL | 5432 |
| Kafka | 9092 |
| Redis | 6379 |
| MinIO | 9000 and 9001 |
| Keycloak (optional `federation` profile) | 8090 |

## Service boundaries

Every service owns its own database and its own tables. No service reads or
writes another service's tables. Cross service references are carried as
external identifiers, and cross service workflows are coordinated with domain
events and explicit state machines, never with distributed transactions.

## Mobile

Flutter applications ship from `mobile/`, sharing two packages. Selam Staff
(`selam_staff`) signs in every role and opens the work its permissions allow.
The nurse and doctor applications work against the real services through the gateway: the
nursing station and scores, observations, the medication record with offline
doses through an encrypted outbox, and the controlled-drug witness. The patient
and management applications are screens without a working backend yet. See
`docs/mobile.md`.

## Status

Measured on 20 December 2026; see `docs/assessment/2026-12-architecture-assessment.md`.

- Working and tested over HTTP: identity (sign-in, tokens, MFA, sessions, user
  administration, facility switching), organisation structure and approved
  prices (`docs/organization-service.md`), the audit trail from every service's
  outbox through Kafka, with search (`docs/audit-service.md`), patient
  registration with duplicate detection and facility isolation, patient cards
  with scan-to-open (`docs/patient-card.md`), appointments and the clinic queue
  (`docs/appointments.md`), triage and consultation (`docs/triage.md`,
  `docs/consultation.md`), laboratory (`docs/laboratory.md`), pharmacy
  (`docs/pharmacy.md`), billing and the cashier (`docs/billing.md`), admission,
  wards and beds to discharge (`docs/admission.md`), staff messages and
  tasks (`docs/messages-tasks.md`), ward observations and
  the medication administration record (`docs/nursing.md`), treatment plans
  (`docs/treatment-plans.md`), gateway
  routing and edge security.
- Tested in a browser against the whole stack: the brief's workflows 1, 2, 3,
  4, 5, 6, 7 and 13 (`docs/e2e-tests.md`), workflow 3 with payment before
  dispensing and a supervisor's deferral.
- Schema only: insurance.
- Every data-owning service starts against PostgreSQL and applies its migrations
  (`mvn verify` runs this check).
- Mobile: every package analyzes clean and its tests pass on Flutter 3.50. The
  nurse and doctor applications passed contract tests against the running
  stack, and the nurse application's web build was driven in Chromium against
  it. The staff application passed as thirteen demo users, was driven in
  Chromium, and its Android debug APK builds; it has not been started on a
  device or emulator here. No iOS build has been run.

The assessment's section 10 gives the build order.

## Licence

Proprietary. Internal use by Selam Health Group and its implementation partner.
