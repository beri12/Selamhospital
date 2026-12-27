# Radiology and PACS

This is phase 1 of the integrated-hospital upgrade: imaging orders, from the
doctor's request to the radiologist's signed report in the patient's record.
The work is done in steps; the table at the end says which are finished.

## Decisions

- **Same stack.** The radiology service is one more Spring Boot service on
  Kafka, with the identity service's tokens and permissions, its own
  PostgreSQL database (`radiology_db`) and the transactional outbox, like the
  laboratory. No RabbitMQ or Keycloak is added.
- **PACS both ways.** A hospital without a PACS runs Orthanc, which ships with
  Selam. A hospital with one connects it instead. The radiology service talks
  to either through one class, `PacsGateway`. Images are found with standard
  DICOMweb (QIDO-RS), which any modern PACS serves. Only the modality
  worklist uses Orthanc's own API, and it can be turned off for a PACS that
  takes its worklist from elsewhere.
- **Viewer.** Images are shown in OHIF, a DICOM viewer, against the PACS's
  DICOMweb. Selam does not draw images itself, so no ordinary picture is ever
  passed off as a diagnostic viewer. OHIF describes itself as "for
  investigational use only": it is not a certified medical device. A
  hospital that reads images for diagnosis needs a viewer approved for that
  by its regulator, connected to the same PACS.
- **Devices are simulated until proven.** Development uses a simulated
  modality, `tools/modality-simulator`, that reads the worklist and sends
  synthetic images marked "SIMULATED - NOT FOR DIAGNOSIS". No CT, MRI, X-ray or ultrasound machine is called
  integrated until it has been connected and tested at a hospital, using its
  manufacturer's DICOM conformance statement.

## Who does what

| Permission | Held by | Allows |
|---|---|---|
| `order.place` | doctor, medical director | Order an examination; record having seen the report |
| `imaging.perform` | radiographer, radiologist | Schedule, mark arrived, record contrast, start and complete examinations |
| `imaging.report` | radiologist | Write, sign and add to reports |
| `imaging.catalogue.manage` | radiologist, hospital administrator | Keep the list of examinations offered |

The radiographer is a new role. Every permission is checked by the service,
not only by the screen, and every exam is limited to the user's facility.

## From order to report

```
Doctor orders  ->  Scheduled  ->  Arrived  ->  In progress  ->  Images in PACS  ->  Reported  ->  Signed  ->  In the EMR
 (clinical)        (accession no.,          (contrast       (simulated modality   (draft)     (final)     (event to
                    room, time)              recorded)        or a real one)                              clinical)
```

1. **Ordered.** The doctor picks an examination from the radiology catalogue
   in the consultation and writes the clinical question the report must
   answer; the screen asks for it, and the radiographer and radiologist see
   it on the exam. The clinical service publishes `OrderPlaced` with
   order type `IMAGING`; the radiology service makes one exam from it, once
   even if the event arrives twice. An examination not offered is kept as
   refused, with the reason, for the doctor to see.
2. **Scheduled.** A radiographer gives it a time, a room and, optionally,
   the AE title of the scanner. The exam gets an **accession number**, unique per facility, such as
   `BOLE26000123`: up to six letters of the facility code, the year's last
   two digits, and a six-digit number counted per facility and year. DICOM
   allows an accession number at most 16 characters, so a longer form would
   be cut off by scanners. This number is what ties the images to the exam.
3. **Arrived and in progress.** The radiographer confirms the patient's
   identity against the record; the exam cannot start without it. Contrast,
   if the examination uses it, is recorded with the agent, dose, route and
   any reaction; a reaction needs a description, and an examination that
   requires contrast cannot be completed without a record of it.
4. **Images.** The modality sends the study to the PACS with the accession
   number. The service looks for it by accession number (QIDO-RS) when the
   scan is completed, and whenever someone presses "look for images". It is
   attached only if exactly one study carries the number and its patient ID
   is the patient's MRN at this branch. Otherwise nothing is attached, the
   exam shows the problem in words, and a mismatch of patient goes out as
   `ImagingPatientMismatch`. With a PACS connected, a report cannot be
   signed until images are attached.
5. **Reported.** The radiologist opens the study in OHIF, writes findings
   and an impression, and signs the version they read. A signed report is never changed; corrections are addenda, each
   signed and dated.
6. **In the EMR.** Signing publishes `ImagingReportSigned` (without the
   report's text). The consultation screen reads the signed report from the
   radiology service, as it does laboratory results, and the doctor records
   having seen it; an addendum asks them to look again.

Every step is audited: who, when, from which facility.

## The PACS link

### Modality worklist

Scanners learn which patients to scan from a DICOM Modality Worklist
(C-FIND), so the radiographer does not retype names. With
`PACS_WORKLIST=orthanc`, booking an exam writes an entry into Orthanc's
worklists plugin (version 1.0, through `POST /worklists/create`, stored in
Orthanc's database). The entry carries:
- the patient's MRN at this branch as Patient ID;
- the name, date of birth and sex;
- the accession number, modality, start date and time in the branch's time
  zone, and the scanner's AE title if one was given.

A patient with no MRN at the branch cannot be booked while a PACS is
connected, because the images could not be matched to them.

- **Rebooking** replaces the entry.
- **Cancelling** removes it.
- **When images arrive**, Orthanc removes the entry itself.
- **If the PACS cannot be reached**, the booking still stands. The exam shows
  that its worklist entry failed, and the radiographer can send it again.

This was checked against Orthanc 1.13.1 on 26 December 2026, by hand and in
`PacsIT`, which runs that Orthanc in a container. With `PACS_WORKLIST=none`,
the hospital's own RIS or PACS provides the worklist.

### Settings (radiology service)

| Variable | Meaning |
|---|---|
| `PACS_DICOMWEB_URL` | The PACS's DICOMweb root, such as `http://orthanc:8042/dicom-web`. Empty: no PACS, and the service says so. |
| `PACS_WORKLIST` | `orthanc` or `none` |
| `PACS_ORTHANC_URL` | Orthanc's REST root, for the worklist |
| `PACS_USERNAME`, `PACS_PASSWORD` | HTTP basic credentials, if the PACS asks for them |
| `PACS_VIEWER_URL` | The viewer address for a user's browser; `{studyInstanceUid}` is replaced |

### Orthanc as shipped

Compose and `selam-local.ps1 up -Pacs` run the image this was tested with,
pinned by digest. That image is Orthanc 1.13.1 with the DICOMweb, worklists
and OHIF plugins:
- the web interface and OHIF are at `http://localhost:8042`, as user `selam`;
- DICOM is AE title `SELAMPACS` on port 4242;
- only the scanners listed in `ORTHANC__DICOM_MODALITIES` may query the
  worklist or send images. `SIMCT`, the simulator, is listed; add each real
  scanner by its AE title.

**Limits, said plainly:**
- **Orthanc's sign-in is its own, not Selam's.** Anyone with the Orthanc
  password can see every study, whatever their Selam role. That is acceptable
  on one computer. Before real patients, Orthanc must sit behind
  authorisation tied to Selam's tokens, such as Orthanc's authorization
  plugin with a token service. That is not built yet.
- **One PACS serves one organisation.** Accession numbers are unique per
  branch, and two organisations can both have a branch coded BOLE.
- **The viewer is not certified for diagnosis.**

### The simulated scanner

`tools/modality-simulator/simulate.py` does what a scanner does, over DICOM:
1. it asks the worklist for the exam's accession number;
2. it makes a series of synthetic phantom images;
3. it sends them to the PACS under the worklist's study.

Every image is labelled "SIMULATED - NOT FOR DIAGNOSIS": the manufacturer
says "Selam modality simulator", and the pixels are a plain disc. It exists
to test the workflow. Passing tests with it says nothing about any real
scanner.

```powershell
cd tools\modality-simulator
python -m venv .venv
.venv\Scripts\pip install -r requirements.txt
.venv\Scripts\python simulate.py --list
.venv\Scripts\python simulate.py --accession BOLE27000001
```

`--patient-id OTHER` sends the images under another patient ID, to see the
mismatch caught.

## The screens

- **Radiology** (`/radiology`), for radiographers and radiologists. Tabs
  follow the exam: to book, booked, being scanned, to report, reported. A
  radiographer starts at "To book", a radiologist at "To report", and each
  sees only the steps their permissions allow. The exam panel shows:
  - the patient, the order and the clinical question;
  - the booking form (date and time are the branch's clock, wherever the
    screen is), with the scanner's AE title;
  - the worklist state, and "Send to the worklist again" if it failed;
  - arrival, which needs a tick that identity was checked against the
    record;
  - contrast and any reaction; start and completion;
  - the images: counts, any problem in words, "Look for images", and "Open
    the images in the viewer", which opens OHIF in a new tab;
  - the report: findings and impression, saved as a draft, then signed.
    "Sign" stays off until the draft is saved unchanged and, with a PACS,
    until images are attached, so what is signed is what was read. After
    signing, only addenda.
- **Imaging examinations** (`/radiology/procedures`), for radiologists and
  hospital administrators: the list doctors order from.
- **Imaging** in the consultation: order with priority and clinical question,
  follow each exam, read the signed report and addenda, open the images, and
  record "I have read this report". Drafts are never shown to the doctor; the
  service does not send them.

![The radiologist's exam panel after signing, from the browser test](screenshots/radiology-report.png)

![The simulated study in OHIF, from the browser test](screenshots/ohif-viewer-simulated.png)

### Tested

The browser test `frontend/e2e/radiology-pacs.spec.ts` runs the whole path
against the real services, Orthanc and the simulated scanner:
1. the doctor orders a CT head with a question;
2. the radiographer books it on scanner `SIMCT`;
3. the simulator finds it in the worklist, the patient arrives, the scan
   starts, and the simulator sends six images;
4. completing the scan attaches them;
5. the radiologist opens the study in OHIF, saves a draft (which the doctor
   cannot see) and signs;
6. the doctor reads the report and records it.

Without a PACS, the test is reported as skipped, with the reason.

## Steps

| Step | What | State |
|---|---|---|
| 1 | This plan | done |
| 2 | Identity: radiographer role, imaging permissions | done |
| 3 | Radiology service: catalogue, orders, scheduling, accession numbers, contrast, acquisition status, reports, addenda; gateway route, compose, local scripts | done (images from the PACS come in step 5) |
| 4 | Clinical: imaging orders checked against the catalogue (reports are read from radiology by the consultation screen, step 6) | done |
| 5 | PACS gateway, Orthanc, worklist, simulated modality, OHIF | done |
| 6 | Angular: radiology worklist, exam and reporting screen, consultation imaging panel, catalogue; browser test | done |

Still open after step 6, before real patients:
- authorisation in front of Orthanc tied to Selam's roles;
- a certified diagnostic viewer where diagnosis is made;
- previous examinations shown beside the current one;
- each real scanner tested against its DICOM conformance statement.

Laboratory analysers (HL7 v2, ASTM) came next: see `docs/laboratory.md`.
Later phases, each with its own plan: ECG, ICU monitors, equipment management, telemedicine, AI assistance (always
decision support with a clinician's sign-off).
