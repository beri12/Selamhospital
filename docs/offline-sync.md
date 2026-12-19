# Offline operation and synchronisation

## What keeps working during an outage

Patient lookup for records already held locally, patient registration, the
appointment and queue board, clinical documentation, vital signs, laboratory
order capture, pharmacy dispensing against local stock, billing capture, and
local printing and barcode work.

## What does not

Cross branch patient lookup, insurance eligibility and claim submission, mobile
money settlement confirmation, central analytics, and anything that needs an
answer from a third party.

## Rules

1. The hospital node is authoritative for what it commits during the
   disconnection. The cloud never overwrites a locally committed clinical
   transaction on reconnection.
2. Every offline operation is created with a client side UUID, so a replay can
   never create a second row.
3. Events are written to a durable local queue in causal order. Registration
   syncs before the encounter that refers to it. A payment syncs before the
   receipt that confirms it.
4. Synchronisation uses idempotency keys and per aggregate sequence numbers.
5. A conflict is never resolved silently. Clinical conflicts are presented to a
   clinician with both versions, their author and their time. The version not
   chosen is kept as superseded.
6. A signed clinical document is never overwritten. A correction creates a new
   version that points at the one it replaces.
7. Payments and stock movements carry stronger controls, a provider reference, a
   status check call, and a reconciliation report.
8. Every screen that commits a clinical or financial transaction shows the sync
   state: local, syncing, synced or failed.

## Data at rest on the hospital node

Only the data the node needs. The whole group database is never replicated to a
branch. Each node holds its own facility rows, the patients seen at that
facility, the catalogue and price list, and the stock for its own warehouses.
