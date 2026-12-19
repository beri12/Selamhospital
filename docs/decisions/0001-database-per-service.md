# 1. One database per service

Date: 2026-01-15
Status: Accepted

## Context

Twenty services, one hospital group, a small team, and a budget that does not
stretch to twenty database clusters on day one.

## Decision

Each service owns its own database and its own tables. No service reads or
writes another service's tables, ever. The databases may share a PostgreSQL
cluster at the start to keep cost down, but each has its own database, its own
role and its own credentials, so the boundary is enforced by the database and
not by a convention that erodes under deadline pressure.

## Consequences

A cross service join is impossible, which is the point. Where a screen needs
data from two services, either the caller composes it, or a read model is built
from events in the analytics service.

Moving a database to its own cluster later is a connection string change, not a
rewrite.

The cost is duplication: a patient name appears in the clinical read model as
well as the patient registry. That is accepted, and the registry remains the
only place it can be changed.
