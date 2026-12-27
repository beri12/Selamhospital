# Selam mobile, Flutter

One repository, five applications, two shared packages.

```
mobile/
  apps/
    selam_staff/       Every role in one application, by permission
    selam_nurse/       Ward nurses: observations, medicines, the witness
    selam_doctor/      Doctors on the ward: inpatients, scores, the chart
    selam_patient/     Patients and guardians
    selam_manage/      Executives and branch administrators
  packages/
    selam_core/        API client, session, offline outbox, models, clinical rules
    selam_ui/          Design tokens, theme, and the shared widgets
```

## Why Flutter here

A ward runs on whatever phones the staff already own, which in Ethiopia means a
long tail of mid range Android alongside a few iPhones. Flutter draws its own
widgets, so the medication round looks and behaves the same on a four year old
Android 8 device as on a new one, and one team ships every application.

## Running it

```bash
dart pub global activate melos 6.3.3
melos bootstrap

cd apps/selam_staff && flutter run     # an Android emulator finds the gateway on this computer
cd apps/selam_patient && flutter run
cd apps/selam_nurse && flutter run --dart-define=SELAM_GATEWAY=https://gateway.example.hospital

melos run test        # all packages
melos run analyze     # static analysis, treats warnings as errors
```

## The rules this code holds to

1. A clinical rule lives in `selam_core` as a pure function with a unit test.
   The widget calls it. It is never reimplemented in a screen.
2. A dose that can wait goes through the outbox, so offline is the normal
   path for it. What must be seen at once (a scored observation, a controlled
   dose and its witness) is sent live and refused clearly when there is no
   network.
3. Every write carries an idempotency key created when the form opened, so a
   retry on a weak connection cannot book twice or give a dose twice.
4. The device holds only what this user needs for this shift, encrypted, and
   wipes it when the session ends.
5. Nothing clinical is logged, and a push payload carries an identifier only.
6. The ward applications call the gateway, which every service sits behind;
   the services check every permission again. See `docs/mobile.md`.
