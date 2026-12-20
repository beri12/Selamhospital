# Mobile architecture

Three Flutter applications, two shared packages, one backend for frontends.

## Why three applications and not one

A patient application and a clinician application have different threat models,
different release cadences and different store listings. Putting a medication
administration record inside the application a patient installs means every
patient build ships clinical code and every clinical release waits on a
consumer review queue. They are split instead.

| Application | Audience | Holds on the device |
| --- | --- | --- |
| `selam_patient` | patients and guardians | appointment times, released results, balance |
| `selam_clinician` | doctors and nurses | the current shift only, encrypted, wiped at sign out |
| `selam_manage` | branch and group managers | aggregates, never a patient row |

## Packages

```
mobile/
  packages/
    selam_core/   api client, session, outbox, clinical rules, models
    selam_ui/     theme, tokens, the widgets that carry a clinical meaning
  apps/
    selam_patient/
    selam_clinician/
    selam_manage/
```

The rules that decide what a screen is allowed to show live in `selam_core`
and are unit tested there. `calculateNewsScore` and `presentResult` exist once.
Continuous integration fails the build if either looks reimplemented inside an
application, because two screens disagreeing about the same patient is the
failure mode that matters.

## The backend for frontends

The applications call `mobile-bff-service` and never a domain service. A ward
round screen needs the patient, the latest observations, the active orders and
the outstanding results. Over a hospital connection those are five requests and
five chances to half load. The BFF composes them server side, asks the domain
services in parallel, and returns one payload trimmed to what the screen
renders.

Two properties follow from that, and both are deliberate.

A slow service degrades one card rather than the screen. The home summary names
what is missing in a `degraded` list, so the application can say "balance
unavailable" instead of showing a blank or a spinner that never resolves.

A value the patient should not read alone never leaves the server. The BFF
strips it from the payload for any result flagged for clinician contact, so a
client side bug cannot expose a potassium of 6.8 to someone standing at a bus
stop.

## Offline

Every write goes to a local Drift table first, not to the network.

```
tap -> outbox row (idempotency key, sequence, dependsOn) -> sender -> BFF
```

The sender drains in order and stops at the first failure, because a vitals
observation recorded before a medication dose has to reach the server in that
order. Each row carries an idempotency key created at the moment of the tap, so
a replay after a reconnection is the same write and not a second dose. After
eight failed attempts a row stops retrying and is marked for reconciliation, so
a nurse is told rather than left to assume it went.

`ALREADY_PROCESSED` from the server is success. A 5xx is a retry. A 4xx that is
not idempotency related is a rejection the user has to see.

## The device never decides a clinical question

The medication state machine in `administration_controller.dart` refuses to
enable the give button until the wristband scan and the product scan both pass.
An allergy in the same drug class blocks the dose and the override needs a typed
reason of at least ten characters. A controlled drug will not record without a
second nurse. These are enforced again on the server; the device copy exists so
the refusal is immediate and works during an outage, not so the server can trust
it.

## Accessibility and the ward

Text scale is clamped between 1.0 and 2.0 rather than left unbounded, so a
clinical screen cannot be scaled into an unreadable state mid round. Touch
targets are 48 dp, list rows 72 dp, because the realistic user has one glove on.
Critical banners announce through `SemanticsService.announce` and require an
acknowledgement, so a screen reader user is not relying on colour.
`SelamStatusChip` takes a tone and never a colour, which is what keeps meaning
and paint from drifting apart.

The ward dark theme is a separate `ColorScheme`, not a dimmed light theme. On a
night shift the surfaces drop but the critical red holds its contrast ratio.

## Running it

```
make mobile-bootstrap   # melos bootstrap
make mobile-patient     # flutter run, patient application
make mobile-clinician   # flutter run, clinician application
make mobile-test        # melos run test across packages and apps
```

Needs Flutter 3.47 or newer (3.50 in CI). In this SDK the Material and
Cupertino widgets come from the `material_ui` and `cupertino_ui` packages on
pub.dev, not from `package:flutter/material.dart`, which is deprecated.

Fonts are bundled in `packages/selam_ui/assets/fonts` (Inter, Space Grotesk,
Noto Sans Ethiopic, all under the SIL Open Font License) and referenced as
`packages/selam_ui/<Family>`, so every app gets them through the package.
`SelamTheme.ethiopic` switches every text style to Noto Sans Ethiopic with a
taller line for Ge'ez; `test/theme_test.dart` checks that the fonts load and
that the switch reaches each style.
