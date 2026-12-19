# Event contracts

One JSON Schema per event type, versioned in the file name and in the
`eventVersion` field.

Rules that the build enforces:

1. A published event validates against its schema or it is not published.
2. A change that removes a field or narrows a type is a new version, never an
   edit of the existing one. Both versions run side by side until every
   consumer has moved.
3. No event carries a password, an access token, a full clinical note or a
   result value. It carries identifiers, and a consumer that is allowed to see
   the detail fetches it over the API with its own token.
4. Every consumer is idempotent and keeps a `processed_event` row.
5. Anything that cannot be processed after its retries goes to `selam.dlq` with
   the original event and the failure, and raises an alert.

The full event list is in `docs/architecture.md`.
