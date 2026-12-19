# Working on Selam HMS

## Branches and commits

`main` is deployable. Work happens on `feature/<short-name>` and merges by pull
request with one review. Commit messages say what changed and why, in the
imperative.

## Before a pull request

```bash
cd backend && mvn -q verify
cd frontend && npm run lint && npm run test -- --watch=false
cd ai-service && python -m pytest tests -q
```

## Rules that reviewers hold to

1. No service reads another service's tables. If you need data, call the API or
   consume the event.
2. Every repository query filters on `organization_id`. A query without it is a
   cross tenant leak waiting to happen.
3. Money is `BigDecimal` and `NUMERIC(19,4)`. A `double` in a money path is a
   blocking review comment.
4. Every write endpoint accepts an idempotency key.
5. A migration that has shipped is never edited. Add a new one.
6. A clinical rule lives in the domain object, not in the controller, so it
   holds whichever path reaches it.
7. New endpoints need an OpenAPI entry and new events need a schema.
8. Nothing clinical gets logged. Identifiers only.

## Tests that are expected

Domain rules get unit tests: the safety check, the panic value rules, the batch
selection, the invoice arithmetic. Anything that touches a constraint gets an
integration test with Testcontainers, because most registry and billing faults
are constraint faults and an in memory database hides them.
