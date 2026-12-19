# Selam mobile, Flutter

One repository, three applications, two shared packages.

```
mobile/
  apps/
    selam_patient/     Patients and guardians
    selam_clinician/   Doctors and nurses on the ward
    selam_manage/      Executives and branch administrators
  packages/
    selam_core/        API client, session, offline outbox, models, clinical rules
    selam_ui/          Design tokens, theme, and the shared widgets
```

## Why Flutter here

A ward runs on whatever phones the staff already own, which in Ethiopia means a
long tail of mid range Android alongside a few iPhones. Flutter draws its own
widgets, so the medication round looks and behaves the same on a four year old
Android 8 device as on a new one, and one team ships all three applications.

## Running it

```bash
dart pub global activate melos
melos bootstrap

cd apps/selam_patient && flutter run
cd apps/selam_clinician && flutter run

melos run test        # all packages
melos run analyze     # static analysis, treats warnings as errors
```

## The rules this code holds to

1. A clinical rule lives in `selam_core` as a pure function with a unit test.
   The widget calls it. It is never reimplemented in a screen.
2. Every write goes through the outbox. A screen never calls the API directly
   for a write, so offline is the normal path and not a special case.
3. Every write carries an idempotency key created when the form opened, so a
   retry on a weak connection cannot book twice or give a dose twice.
4. The device holds only what this user needs for this shift, encrypted, and
   wipes it when the session ends.
5. Nothing clinical is logged, and a push payload carries an identifier only.
6. A screen talks to the mobile BFF. It never calls a domain service directly.
