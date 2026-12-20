# Organisation service

Port 8094, database `organization_db`. It owns the organisation's profile, its
facilities, departments and locations, the catalogue of billable services, and
their prices. The organisation itself, and the users who work in it, belong to
the identity service. `organization_id` in the token links the two.

## Structure

```
Organisation profile     legal name, country, currency, time zone
└── Hospital             top of its tree, registered by an organisation administrator
    ├── Branch, clinic, specialty centre, laboratory or pharmacy
    │   └── Department   clinical, diagnostic, pharmacy, nursing, support, administrative, finance
    │       └── Location consultation room, triage bay, ward, counter, theatre ...
    └── Department
        └── Location
```

Rules the service enforces:

- A hospital has no parent. Anything under another facility sits under a hospital.
- Codes are unique: facility codes within the organisation, department and
  location codes within their facility.
- Records are deactivated, never deleted. A facility with active branches or
  departments, or a department with active locations, cannot be deactivated
  until those are.
- A facility from another organisation reads as not found.

Who may change what:

| Action | Permission | Facility rule |
|---|---|---|
| Read the structure and the catalogue | any signed-in user | own organisation |
| Set the profile, register a hospital | `facility.manage` | organisation or platform administrator |
| Register a branch, add departments and rooms | `facility.manage` | the facility, or the hospital it sits under, is assigned to the user |
| Add services, draft prices | `tariff.manage` | a facility price needs the same facility rule |
| Approve or reject a price | `billing.approve` | same facility rule, and not the person who drafted it |
| Read prices | `tariff.manage`, `billing.approve` or `billing.invoice` | own organisation |

## Prices

A tariff is the price of one service, for one payer category (cash,
insurance, corporate, staff), from a date. It applies to the whole
organisation, or to one facility, where it takes precedence.

- A tariff is drafted, then approved or rejected by a different person. The
  database refuses a decision by the drafter as well.
- Only approved tariffs price anything. An approved amount never changes; a new
  price is a new tariff.
- Approving a new tariff ends the current one the day before the new one starts.
  A tariff starting before an approved one is refused, not slotted in.
- A tariff cannot start in the past. Dates are calendar days in the facility's
  time zone.
- Prices are in the organisation's currency. Anything else is refused: there is
  no approved exchange rate to convert with.
- `GET /api/v1/catalogue/price` returns the price in force, or `TARIFF_NOT_FOUND`.
  There is no default or fallback amount.

## Events

Written to the outbox in the same transaction and published to Kafka:

| Topic | Event | For |
|---|---|---|
| `selam.facility` (compacted) | `FacilityRegistered` v1, `FacilityChanged` v2 | the patient service (MRN prefixes, refusing unknown or closed facilities); identity (what can be assigned, what a token carries) |
| `selam.department` (compacted) | `DepartmentChanged` v1: id, organisation, facility, code, name, type, status | the appointment service (which clinics take sessions and queues) |
| `selam.tariff` | `TariffApproved`, `TariffClosed` | billing's price cache (`docs/billing.md`); `TariffApproved` carries `serviceName`, added within v1 and optional to readers |

Every message is keyed by its aggregate, so one facility's events stay in
order. Every message carries these headers from the shared outbox publisher:
`selam_event_id`, `selam_event_type`, `selam_event_version`,
`selam_organization_id`, `selam_occurred_at`, and `selam_correlation_id` when
there is one.

**Every facility event carries the facility's whole state:** id,
organisation, parent, code, name, type, and status and time zone.
`FacilityChanged` version 1 carried only name, status and time zone. Version 2
adds parent, code and type. The topic is compacted, which keeps only the
latest event per facility, so that event must be enough on its own for a
service that starts years later. Facility codes never change.

A service keeps its copy with the shared consumer in
`common/.../facility`: set `selam.facilities.reference=true` and add a
`facility_reference` table to its own schema (the patient service's V4 or
identity's V4 migration). The consumer skips event types it does not use,
ignores an event older than the state it holds, and sends unreadable events
to `selam.dlq`. It installs the service's Kafka error handler, so a service
that turns it on declares no other.

## Facility switching

A user assigned to several facilities picks one in the workstation's top bar.
`POST /api/v1/auth/facility` on the identity service moves the session there and
issues new tokens. The session's earlier refresh tokens stop working.
