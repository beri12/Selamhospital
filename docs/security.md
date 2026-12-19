# Security and data governance

## Authentication

The identity service issues the platform's tokens (see
`decisions/0004-identity-service-issues-tokens.md`). Passwords are hashed with
Argon2id. Access tokens are RS256, last fifteen minutes, and are verified by every
service against the published key set. Refresh tokens rotate on every use, and
presenting a used one revokes the whole session. Five failed attempts lock an
account for fifteen minutes. Time-based one-time codes are available to every
user; making them mandatory for clinical and financial roles is the next step
and is not yet enforced. Shared workstations lock after ten idle minutes.

## Authorisation

Three checks must all pass before a clinical read or write:

1. Role. Does this role hold the capability.
2. Facility. Is the user assigned to the facility that owns the record.
3. Care relationship. Is the user part of the care team for this patient, or
   does the action carry a break glass justification.

Break glass opens the record for sixty minutes, demands a written reason,
notifies the medical director, and is reviewed within one working day.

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

## Before production in Ethiopia

Legal and regulatory review covering personal data protection, medical
confidentiality, electronic records and signatures, health sector reporting,
data hosting, retention, payment processing, and medical device and pharmacy
regulation. The architecture supports these requirements, it does not by itself
satisfy them.
