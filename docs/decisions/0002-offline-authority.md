# 2. The hospital node is authoritative during a disconnection

Date: 2026-02-02
Status: Accepted

## Context

Branch connectivity in Ethiopia is good most of the time and absent some of the
time. Care does not stop when the link does.

## Decision

During a disconnection the hospital node is authoritative for the clinical and
financial transactions it commits. On reconnection the cloud accepts those
transactions and never overwrites them.

Conflicts are not resolved automatically for clinical data. Both versions are
presented to a clinician with their author and time, and the version not chosen
is kept as superseded.

Payments and stock movements get stronger controls, because a duplicate there
costs a patient money or a ward its medicine: an idempotency key on every
attempt, a provider status check rather than a guess, and a reconciliation
report that a human signs off.

## Consequences

Every write endpoint accepts an idempotency key and every aggregate carries a
client generated identifier.

Some data cannot be offline at all: cross branch patient lookup, insurance
eligibility, and settlement confirmation. The interface says so plainly rather
than failing in a way that looks like a bug.

The cloud is not a master copy. It is a consolidation point.
