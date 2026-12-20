# Selam HMS, Angular workstation

```bash
npm install
npm run start     # http://localhost:4200, proxied to the gateway on 8080
npm run test
npm run build
```

Browser tests of the brief's workflows against the real services, with the
stack started by `e2e/stack.sh up`:

```bash
npm run e2e -- --trace off
```

See `docs/e2e-tests.md`.

## How this maps to the design canvas

Every token in `tailwind.config.js` is the same value as the design system
artboard. Changing a colour here and not there is how a design system drifts, so
the two are kept in step deliberately.

- `app.component.ts` is the layout frame: 232 px rail, 64 px top bar, work area.
- `shared/components/patient-banner.component.ts` is the pinned patient banner.
- `shared/components/sync-chip.component.ts` is the sync chip, driven by the
  real queue rather than a mock.
- `core/sync-queue.service.ts` is the offline write queue. It keeps order and
  replays with the original idempotency key.
- `core/idle-lock.service.ts` is the ten minute lock on a shared workstation.

## Structure

```
src/app/
  core/        auth, guards, interceptor, idle lock, sync queue
  shared/      components and models used by more than one feature
  features/    one folder per role area, lazily loaded by the router
```

A feature folder owns its service, its components and its templates. Nothing in
`features/` is imported by another feature. Anything two features need moves to
`shared/`.
