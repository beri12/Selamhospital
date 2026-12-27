# Running everything on your own computer, with your own PostgreSQL

This runs the backend, the Angular web application and the Flutter ward
applications on one computer, against a PostgreSQL server you already have
(the one pgAdmin shows). Data is kept between runs. Written for Windows
PowerShell; the same script runs in PowerShell 7 on macOS and Linux.

Checked on 21 December 2026, on Linux with PowerShell 7.7 and PostgreSQL 16
standing in for a Windows machine. That run:
- created and migrated all ten databases (43 migrations);
- started all twelve services;
- passed all ten browser workflows and both mobile contract tests;
- after a stop and start, still had the same data and sign-ins.

The radiology service (the twelfth, added on 26 December 2026) has not been
through that run yet. It adds one more Java process of up to 512 MB.

Not checked on Windows itself, and the Android emulator has not been run.

## What you need

| Tool | Check | Get it |
| --- | --- | --- |
| Git | `git --version` | git-scm.com |
| JDK 21 | `java -version` says 21 | `winget install EclipseAdoptium.Temurin.21.JDK` |
| Docker Desktop, running | `docker ps` | docker.com (Kafka and Redis run in it) |
| PostgreSQL 14 or newer | pgAdmin connects to it | postgresql.org |
| Node 22.22.3 or newer | `node -v` | `winget install OpenJS.NodeJS.LTS` |
| Flutter 3.47 or newer | `flutter --version` | flutter.dev (only for the mobile applications) |

Maven is not needed: `backend\mvnw.cmd` downloads it.

**Disk space:** about 6 GB in all. That's the Maven libraries (1.3 GB), the
built backend (1.1 GB), the frontend with Playwright's browser (0.7 GB), Kafka
and Redis in Docker (0.5 GB) and Flutter (2.5 GB). Keep at least 10 GB free. A
full drive shows as "There is not enough space on the disk" in the build. To
use another drive, clone the repository there and move the Maven and npm
caches too. Open a new PowerShell window afterwards:

```powershell
[Environment]::SetEnvironmentVariable("MAVEN_USER_HOME", "D:\m2", "User")
[Environment]::SetEnvironmentVariable("MAVEN_OPTS", "-Dmaven.repo.local=D:\m2\repository", "User")
npm config set cache D:\npm-cache
```

The local script follows `-Dmaven.repo.local` in `MAVEN_OPTS`. Docker Desktop
keeps its images on C: unless you change Settings, Resources, Disk image
location.

## 1. The code

```powershell
git clone https://github.com/beri12/Selamhospital.git
cd Selamhospital
git checkout main
git pull origin main
```

If you already have a copy, the last two lines bring it up to date. Then build
again (step 2) and run the script (step 3): each service applies its new
database migrations itself when it starts.

## 2. Build the backend

```powershell
cd backend
.\mvnw.cmd -B package -DskipTests
cd ..
```

To build and run every backend test as well (Docker must be running, the
tests start their own PostgreSQL):

```powershell
cd backend; .\mvnw.cmd -B verify; cd ..
```

## 3. Databases and migrations: one command

The design gives every service a database of its own. The services never
share one, so a single database such as `Selamhospital` is not used: leave it
as it is. The script creates the twelve service databases next to it:

| Service | Database |
| --- | --- |
| identity | `identity_db` |
| organisation | `organization_db` |
| patient | `patient_db` |
| appointment | `appointment_db` |
| clinical | `clinical_db` |
| laboratory | `laboratory_db` |
| radiology | `radiology_db` |
| pharmacy | `pharmacy_db` |
| billing | `billing_db` |
| admission | `admission_db` |
| notification (messages and tasks) | `notification_db` |
| audit | `audit_db` |

```powershell
.\scripts\local\selam-local.ps1 up
```

It asks for the password of PostgreSQL user `postgres`. Options:
- Use another user or port: `-PgUser me -PgPort 5433`.
- Set `$env:SELAM_PG_PASSWORD` first, and it won't ask.
- If Windows refuses to run scripts, run
  `powershell -ExecutionPolicy Bypass -File .\scripts\local\selam-local.ps1 up`.

What it does:
1. Creates any service database that is missing. Existing ones are never
   touched.
2. Makes identity's signing key and data key, once, in `.local\keys`. Keep
   them: they let sign-ins and stored MFA secrets survive a restart.
3. Starts Kafka (port 59092) and Redis (port 56379) in Docker.
4. Starts the twelve services. **Each service runs its own Flyway migrations
   as it starts.** That is the migration step: there is nothing to run by
   hand, and later migrations apply the same way on the next `up`.
5. Waits until every service reports it has started. The gateway is on
   http://localhost:8080 and the logs are in `.local\logs`.

To see the migrations in pgAdmin, refresh **Databases**, then open any service
database, for example `patient_db`. Its `flyway_schema_history` table lists
every migration applied, and each should say `success = true`:

```sql
SELECT version, description, success, installed_on FROM flyway_schema_history ORDER BY installed_rank;
```

Other commands:

```powershell
.\scripts\local\selam-local.ps1 status   # which services are running
.\scripts\local\selam-local.ps1 down     # stop everything; your data stays
```

### Radiology images (optional)

To try radiology with images, start with `-Pacs`:

```powershell
.\scripts\local\selam-local.ps1 up -Pacs
```

This also runs Orthanc in Docker as the PACS. The image is about 1.6 GB, so
the script wants 4 GB free first. Orthanc's web page and the OHIF viewer are
at http://localhost:8042, user `selam`, password `change_me_locally`.
`tools\modality-simulator` stands in for the scanner; see
[radiology.md](radiology.md). Without `-Pacs`, radiology still works, but
it says no PACS is connected and shows no images.

### Laboratory analysers (optional)

To try results arriving from an analyser, start with `-Analysers`:

```powershell
.\scripts\local\selam-local.ps1 up -Analysers
```

The laboratory service then listens on port 2575 (HL7 v2) and 6000 (ASTM), for
this computer only. `tools\analyser-simulator` stands in for the analyser and
needs Python; see [laboratory.md](laboratory.md).

If a service fails to start, the script prints the end of its log. The full
log is in `.local\logs\<service>.log`. Two common causes:
- A port is already in use (8080 to 8095, 8042 and 4242 with `-Pacs`, and 2575 and 6000
  with `-Analysers`).
- The jars are missing because step 2 was skipped.

## 4. The demo hospital and its users

The script creates the first administrator once: organisation `SELAM`, user
`e2eadmin`. The browser tests build a demo hospital on top of that:
- the Bole and Piassa facilities;
- a clinic, prices, a laboratory catalogue, a CT examination, a formulary and a ward with beds;
- the staff below.

Run it once:

```powershell
cd frontend
npm ci
npx playwright install chromium
npx playwright test
```

This runs the twelve end-to-end workflows in a real browser:
- registration and the patient card;
- appointment, triage and consultation;
- prescription, payment and dispensing;
- laboratory;
- a laboratory analyser's results (skipped, with the reason, unless you started with `-Analysers` and set the ports; see below);
- radiology, through the PACS (skipped, with the reason, unless you started with `-Pacs`; see below);
- admission and discharge;
- ward observations and medicines;
- split payment;
- charge capture;
- break-glass.

They should all pass. They also leave their test patients in your
databases.

To run the radiology workflow with images, start with `-Pacs`, set up the
simulated scanner once (section 3 and [radiology.md](radiology.md)), and tell
the test where things are:

```powershell
$env:E2E_PACS_DICOM_PORT = '4242'
$env:ORTHANC_PASSWORD = 'change_me_locally'
$env:E2E_SIMULATOR_PYTHON = "$PWD\..\tools\modality-simulator\.venv\Scripts\python.exe"
npx playwright test radiology-pacs
```

For the analyser workflow, start with `-Analysers` and give the ports:

```powershell
$env:E2E_ANALYSER_HL7_PORT = '2575'
$env:E2E_ANALYSER_ASTM_PORT = '6000'
$env:E2E_SIMULATOR_PYTHON = 'python'
npx playwright test laboratory-analyser
```

Run these from the `frontend` folder. These are made-up test records, not real people.

Every demo user signs in to organisation `SELAM` with the password
`workstation pass phrase 2027`. This is test data only; never use these
accounts in production.

| User | Role |
| --- | --- |
| `hana.admin` | Hospital administrator |
| `abeba.reception` | Receptionist (Bole) |
| `mulu.reception` | Receptionist (Piassa) |
| `dawit.doctor`, `eden.doctor` | Doctor |
| `selam.nurse` | Nurse |
| `kebede.lab` | Laboratory technician |
| `lemlem.path` | Pathologist |
| `bereket.rad` | Radiographer |
| `meron.radiol` | Radiologist |
| `hirut.pharm` | Pharmacist |
| `kebede.store` | Inventory officer |
| `tigist.cash`, `ruth.cash`, `samuel.cash` | Cashier |
| `yonas.acct`, `saba.acct` | Accountant |
| `meseret.md` | Medical director |

Clinical, financial and administrative roles must set up an authenticator
app within seven days of the account being made. After that, the web
application asks for a one-time code at sign-in.

## 5. The web application

```powershell
cd frontend
npm run start
```

Open http://localhost:4200 and sign in as any user above. The development
server forwards `/api` calls to the gateway on port 8080.

To check the frontend without the backend:

```powershell
npm run lint
npx ng build
npm run test -- --watch=false   # Vitest with jsdom: no browser needed
```

## 6. The mobile applications (Flutter)

Analyse and unit-test the whole workspace:

```powershell
dart pub global activate melos 6.3.3
cd mobile
melos bootstrap
melos run analyze
melos run test
```

Run the contract tests against the running backend. They need step 4 done
first:

```powershell
cd mobile\apps\selam_nurse;  $env:SELAM_GATEWAY = "http://localhost:8080"; flutter test test\contract
cd ..\selam_doctor;          flutter test test\contract
cd ..\selam_staff;           flutter test test\contract
```

**On the Android emulator** (Android Studio). The emulator reaches your
computer at 10.0.2.2:

```powershell
cd mobile\apps\selam_staff
flutter run
```

Selam Staff is for every role: sign in as any user from section 4 and it opens
that person's work. A debug build on Android uses 10.0.2.2:8080 by itself.
The nurse-only and doctor-only applications need the address:

```powershell
cd mobile\apps\selam_nurse
flutter run --dart-define=SELAM_GATEWAY=http://10.0.2.2:8080
```

To make an emulator: in Android Studio, More Actions > Virtual Device Manager >
Create device, choose a phone and a system image, and press the play button.
`flutter doctor` says what is still missing, and
`flutter doctor --android-licenses` accepts the SDK's licences.

Debug builds allow plain `http` for this. Release builds refuse it, and
production uses `https`. On a phone on the same Wi-Fi, use your computer's
address from `ipconfig` in place of 10.0.2.2.

**In a browser.** The gateway has no CORS rules, so the web build is served
from the same address as a small forwarding server:

```powershell
cd mobile\apps\selam_nurse
flutter build web --no-web-resources-cdn --dart-define=SELAM_GATEWAY=http://localhost:5100
node ..\..\..\scripts\local\serve-mobile-web.mjs build\web 5100
```

Open http://localhost:5100 and sign in as `selam.nurse`. For the doctor
application, do the same in `selam_doctor` with port 5101 and sign in as
`dawit.doctor`.

## 7. Merging into main

When everything above passes, merge on GitHub with a pull request from
`claude/sweet-noether-li5m60` into `main`. CI then runs on it too. Or merge
locally:

```powershell
git checkout main
git pull origin main
git merge --no-ff claude/sweet-noether-li5m60
git push origin main
```

## Not covered by this script

- The Docker Compose route (`infra/docker-compose.yml`) is a different way to
  run the same services. Its images now build, but it has not been run end to
  end.
- The mobile backend-for-frontend and insurance services are
  not started: the applications above do not call them.
- The AI service is not started.
