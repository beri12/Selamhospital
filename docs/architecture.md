# Architecture

## Layers

1. Clients. Angular workstation applications, three Flutter applications
   (patient, clinician, manage), and an Electron shell for workstations that
   need local printing and scanner access. The Flutter applications reach the
   platform through the mobile backend for frontends, never through a domain
   service directly.
2. Edge. Load balancer, web application firewall, cloud API gateway, and a
   second gateway inside each hospital so that local clients keep working when
   the wide area link is down.
3. Services. Twenty bounded contexts, each owning its API, its database and the
   events it publishes.
4. Data. PostgreSQL per service, Redis for cache and short lived state, Kafka
   for domain events, object storage for documents, a PACS for imaging, and a
   warehouse for analytics.
5. Platform. Docker, Kubernetes in the cloud, a smaller container host on
   premises, backup, monitoring and CI.

## Service list and ownership

| Service | Owns | Publishes |
|---|---|---|
| identity | users, roles, permissions, facility access, sessions | UserCreated, UserSuspended |
| organization | organisations, hospitals, branches, departments, rooms | FacilityCreated |
| patient | patients, identifiers, contacts, consents, merges | PatientRegistered, PatientMerged |
| appointment | schedules, slots, appointments, queues | AppointmentBooked, AppointmentCancelled, QueueTicketIssued |
| clinical | encounters, notes, diagnoses, vitals, orders | EncounterStarted, DiagnosisRecorded, OrderPlaced, EncounterSigned |
| admission | admissions, bed assignments, transfers, discharges | PatientAdmitted, BedAssigned, PatientDischarged |
| laboratory | catalogue, orders, samples, results, controls | LabOrderCreated, LabSampleCollected, LabResultVerified |
| radiology | imaging orders, studies, reports | ImagingOrderCreated, ImagingReportApproved |
| pharmacy | medicines, batches, stock, prescriptions, dispensing | PrescriptionCreated, MedicineDispensed, StockBelowReorderLevel |
| billing | catalogue, prices, invoices, payments, ledger | InvoiceCreated, PaymentCompleted, PaymentFailed |
| insurance | payers, plans, eligibility, preauthorisation, claims | ClaimSubmitted, ClaimSettled, ClaimRejected |
| inventory | products, warehouses, balances, purchase orders | GoodsReceived, StockTransferred |
| theatre | surgery requests, schedules, checklists, records | SurgeryScheduled, SurgeryCompleted |
| hr | employees, contracts, shifts, attendance, payroll | ShiftPublished |
| telemedicine | sessions, participants, consents | SessionStarted, SessionEnded |
| notification | staff conversations and tasks (built); templates, requests, deliveries, preferences | NotificationDelivered, NotificationFailed |
| integration | adapters for HL7, FHIR, DICOM, payers, payment, SMS | DeviceResultReceived |
| ai | requests, outputs, model versions, feedback | AiDraftProduced |
| analytics | read models, materialised views, exports | none |
| audit | append only access and change log | none |
| mobile BFF | nothing, it owns no data | none |

## Communication rules

Synchronous REST is used when the caller needs an answer to continue, for
example an eligibility check at the desk. Everything else is a domain event on
Kafka. Events carry references, never whole clinical records.

Reliable publication uses the transactional outbox. A service writes its
business rows and an outbox row in the same database transaction, and a
separate poller publishes and marks the row as sent. Consumers are idempotent
and keep a processed event table keyed by event identifier.

Multi service workflows such as admission, discharge and claim submission are
written as explicit state machines. There are no distributed transactions.

## Tenancy

Every row carries `organization_id` and, where it is meaningful, `facility_id`.
The gateway resolves both from the access token and puts them in a request
scoped context. Repository queries are filtered on them, and integration tests
assert that a query without the filter fails.

## Identity of a patient

Each hospital keeps a local medical record number. A master patient identifier
is held by the patient service and links the local numbers. A cross branch
lookup returns the master record only to a user whose role and facility allow
it, and every such read is written to the audit service.
