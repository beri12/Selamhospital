# Audit service

Port 8092, database `audit_db`. It stores the append-only trail of sensitive
reads and changes made in every service, and lets the people allowed to read
it search it.

## How a row reaches the trail

```
service method marked @Audited, or identity's SecurityEvents
  └─ AuditAspect          runs outside the method's transaction, records the outcome
      └─ OutboxAuditSink  inserts the row into that service's own outbox_event table
          └─ OutboxPublisher  sends unpublished rows to Kafka, topic selam.audit
              └─ audit-service AuditConsumer
                  ├─ processed_event  remembers the row id; a redelivery is ignored
                  └─ audit_events     partitioned by year, no update, no delete
```

- **Nothing is lost when the broker is down.** The row is a local insert. It
  waits in the outbox and is sent when Kafka returns. Before this change the
  row went straight to Kafka and was dropped on failure.
- **Care is never slowed by Kafka.** The request no longer waits on the
  broker at all. Before, it could wait up to the producer's block time.
- **The row is stored with the change it describes.** If the caller's
  transaction is live, the row joins it. That covers a sign-in, a lockout and a
  password change in identity. If there is no transaction, or the one in
  progress will roll back because the action failed, the row is written in a
  transaction of its own. A refused or failed attempt therefore still reaches
  the trail.
- **An access that cannot be audited does not complete.** If the outbox row
  cannot be written, the read or change fails. When the action had already
  failed, its original error is returned and the audit error is attached to it.

Each row records whether the action went through:

| Outcome | When |
|---|---|
| `SUCCEEDED` | the method returned |
| `DENIED` | authorisation refused it: `AccessDeniedDomainException`, Spring's `AccessDeniedException`, or any domain error with status 403, such as a person approving their own price |
| `FAILED` | any other error, such as a conflict or a validation failure |

A refusal made by `@PreAuthorize` on a controller happens before any audited
method runs. It is not in the trail yet; see open items.

## The consumer

The consumer commits each Kafka offset only after the row is stored. A crash
in between means the row arrives again and is recognised as already stored.
The audit table itself cannot use `ON CONFLICT`, because PostgreSQL refuses it
on a table with an update rule. The `processed_event` table does that job
instead, in the same transaction as the insert.

| Problem | What happens |
|---|---|
| Malformed message: not JSON, a required field missing (`id`, `organizationId`, `action`, `resourceType`, `occurredAt`), a value longer than its column, an unknown outcome, before or after values that are not JSON | Sent unchanged to the dead letter topic `selam.dlq`. The original topic, partition, offset and reason travel in the `kafka_dlt-*` headers. It is never shortened or dropped, and the rows behind it carry on. |
| Anything else, such as the database being unreachable | Retried with growing pauses, up to one minute apart, for as long as it takes. The partition waits rather than skipping a row, because a gap in the trail is worse than a late row. |

Settings, with their environment variables:

| Setting | Variable | Default |
|---|---|---|
| `selam.audit.topic` | `AUDIT_TOPIC` | `selam.audit` |
| `selam.audit.dead-letter-topic` | `AUDIT_DEAD_LETTER_TOPIC` | `selam.dlq` |
| `selam.audit.retry-max-interval-ms` | `AUDIT_RETRY_MAX_INTERVAL_MS` | `60000` |

`infra/kafka/topics.sh` creates both topics. `selam.audit` has 12 partitions
and is kept for a year.

## Reading the trail

`GET /api/v1/audit/events` needs `audit.read`. By default `ORG_ADMIN`,
`AUDITOR` and `SUPER_ADMIN` hold it.

| Parameter | Meaning |
|---|---|
| `from`, `to` | ISO instants. Without them, the 30 days up to now. At most 366 days per search, so only the yearly partitions that range covers are scanned. |
| `facilityId`, `userId`, `resourceType`, `resourceId`, `action`, `outcome`, `breakGlass` | Exact filters. `breakGlass=true` gives the emergency-access report. |
| `page`, `size` | From 0. Size 1 to 200, default 50. |

Results come newest first and are always limited to the reader's
organisation:

- Organisation and platform administrators see the whole organisation.
- Anyone else who holds `audit.read`, such as an auditor assigned to one
  hospital, sees only rows for the facilities they are assigned to. They do not
  see rows that belong to no facility, such as sign-ins. Naming another
  facility in `facilityId` does not widen that.

Before and after values are stored but are not returned by the search, since
they can hold clinical detail. Every search is itself audited as
`AUDIT_SEARCH`, and that row travels the same outbox path as everyone else's.

## Database

- `V1`: `audit_events`, partitioned by year, with a default partition so an
  insert never fails for want of next year's partition. Update and delete are
  rewritten to do nothing.
- `V2`: `outbox_event` and `processed_event`.
- `V3`: `outcome`; `received_at`, the time the audit service stored the row,
  which shows how late a branch's rows arrived after an outage; an index on
  organisation and time.

In each environment, the role the service runs as should hold only `INSERT`
and `SELECT` on `audit_events` and its partitions
(`infra/sql/02-service-roles.sql`). It needs `UPDATE` on `outbox_event`, which
the publisher marks as sent, and the migrations must run as the owning role.

## Tests

- `AuditTrailIT` uses PostgreSQL and Kafka in Testcontainers and runs a real
  consumer:
  - the same row sent twice is stored once;
  - three malformed messages land on `selam.dlq` with their headers, and a valid
    row behind them on the same partition is still stored;
  - update and delete leave the row unchanged;
  - an organisation administrator sees their organisation and nothing of
    another;
  - a facility-bound auditor sees their facility only;
  - a nurse gets 403 and an over-long range gets 400;
  - the administrator's own searches go through the outbox, Kafka and the
    consumer, and back into the trail.
- `AuditAspectTest` drives the aspect through a real proxy. It checks the
  outcome of every kind of failure, and that an audit failure stops a
  successful read without hiding the original error of a failed one.
- `OrganizationApiIT` checks that a person approving their own price, the
  approval by a second person, and the repeat approval all reach the
  organisation service's outbox as `DENIED`, `SUCCEEDED` and `FAILED`, with no
  broker running.

## Open items

- Requests refused by `@PreAuthorize`, before any audited method runs, are not
  recorded. A security-layer access-denied handler should write them too.
- `purpose` is always `treatment`. It should come from break-glass reasons and
  from the screen that made the request, once those exist.
- `before_value` and `after_value` are never filled yet.
- Anyone who can write to `selam.audit` can add rows. In production, Kafka ACLs
  must restrict writes to the services' own principals.
- Partitions beyond 2027 fall into the default partition. A yearly job should
  create the next year's partition.
- There is no Angular screen for the trail yet.
