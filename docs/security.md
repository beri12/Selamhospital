# Security and data governance

## Authentication

OpenID Connect through Keycloak. Access tokens are short lived, refresh tokens
are bound to a device registration, and multi factor authentication is required
for every clinical and financial role. Shared workstations lock after ten idle
minutes.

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
identifier, and before and after values where they matter. Audit rows are
append only. Database roles used by the services have no update or delete grant
on the audit tables.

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
