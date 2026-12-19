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
    notification-service/ SMS, email, push, templates
    integration-service/ HL7, FHIR, DICOM, payment and analyser adapters
    analytics-service/ Read models and reporting endpoints
    audit-service/    Append only audit trail
    mobile-bff-service/ Screen shaped endpoints for the Flutter applications
  ai-service/         Python FastAPI, drafting and forecasting only
  frontend/           Angular workspace, one app per role area
  mobile/             Flutter workspace: patient, clinician and manage apps
                      plus the shared selam_core and selam_ui packages
  desktop/            Electron shell that loads the Angular workstation build
  infra/              Docker compose, Kubernetes manifests, SQL bootstrap
  contracts/          OpenAPI documents and Kafka event schemas
  docs/               Architecture, security, offline, deployment notes
```

## Running it locally

Requirements: Docker and Docker Compose, JDK 21, Maven 3.9, Node 20.

```bash
cp .env.example .env
make infra-up          # PostgreSQL, Kafka, Redis, MinIO, Keycloak, MailHog
make backend-build     # mvn -T 1C clean package
make backend-up        # start the services that are implemented
make frontend-dev      # Angular dev server on http://localhost:4200
make mobile-bootstrap  # melos bootstrap across the Flutter workspace
make mobile-patient    # flutter run, patient application
make mobile-clinician  # flutter run, doctor and nurse application
```

Default local ports

| Component | Port |
|---|---|
| Gateway | 8080 |
| Identity | 8081 |
| Patient | 8082 |
| Appointment | 8083 |
| Clinical | 8084 |
| Laboratory | 8085 |
| Pharmacy | 8086 |
| Billing | 8087 |
| Admission | 8088 |
| Mobile BFF | 8093 |
| AI service | 8000 |
| PostgreSQL | 5432 |
| Kafka | 9092 |
| Redis | 6379 |
| MinIO | 9000 and 9001 |
| Keycloak | 8090 |

## Service boundaries

Every service owns its own database and its own tables. No service reads or
writes another service's tables. Cross service references are carried as
external identifiers, and cross service workflows are coordinated with domain
events and explicit state machines, never with distributed transactions.

## Mobile

Three Flutter applications ship from `mobile/`, sharing two packages. The apps
talk to the mobile backend for frontends and never to a domain service
directly, so a ward screen is one request rather than five. Every write goes
through a local outbox, which is what makes a medication round survive an
outage. See `docs/mobile.md`.

## Status

The repository is a working skeleton with the patient, clinical, laboratory,
pharmacy and billing paths implemented end to end, the mobile core and its
clinical rules implemented and tested in Dart, and the remaining services
scaffolded with their module layout, configuration and migration folder in
place. See `docs/roadmap.md` for the release sequence.

## Licence

Proprietary. Internal use by Selam Health Group and its implementation partner.
