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
  to either through one interface, `PacsGateway`, using standard DICOMweb
  (QIDO-RS to find studies, WADO-RS behind the viewer). Nothing in the
  workflow depends on Orthanc's own REST API.
- **Viewer.** Images are shown in OHIF, a diagnostic DICOM viewer, against the
  PACS's DICOMweb. Selam does not draw images itself, so no ordinary picture
  is ever passed off as a diagnostic viewer.
- **Devices are simulated until proven.** Development uses a simulated
  modality that stores a small test study in the PACS with the exam's
  accession number. No CT, MRI, X-ray or ultrasound machine is called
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
   in the consultation. The clinical service publishes `OrderPlaced` with
   order type `IMAGING`; the radiology service makes one exam from it, once
   even if the event arrives twice. An examination not offered is kept as
   refused, with the reason, for the doctor to see.
2. **Scheduled.** A radiographer gives it a time and a room or modality. The
   exam gets an **accession number**, unique per facility, such as
   `BOLE26000123`: up to six letters of the facility code, the year's last
   two digits, and a six-digit number counted per facility and year. DICOM
   allows an accession number at most 16 characters, so a longer form would
   be cut off by scanners. This number is what ties the images to the exam.
3. **Arrived and in progress.** The patient's identity is confirmed against
   the record (name, date of birth, MRN). If the examination needs contrast,
   the agent, dose, route and any reaction are recorded before it starts.
4. **Images.** The modality sends the study to the PACS with the accession
   number. The service finds it by accession number (QIDO-RS) and records the
   Study Instance UID, the number of series and images, and the time. A
   study whose patient ID does not match the exam's MRN is not attached; it
   is flagged for a person to resolve.
5. **Reported.** The radiologist opens the study in OHIF next to the
   patient's previous examinations, writes findings and an impression, and
   signs. A signed report is never changed; corrections are addenda, each
   signed and dated.
6. **In the EMR.** Signing publishes `ImagingReportSigned`; the clinical
   service shows the report in the consultation and the patient's history,
   and the doctor records having seen it.

Every step is audited: who, when, from which facility.

## Modality worklist

Modalities learn which patients to scan from a DICOM Modality Worklist
(C-FIND), so the radiographer does not retype names. Orthanc serves the
worklist through its worklists plugin, from entries the radiology service
writes when an exam is scheduled. How entries are handed to Orthanc is
settled against the Orthanc version shipped, in step 4, and documented
there. A hospital with its own worklist broker uses that instead.

## Steps

| Step | What | State |
|---|---|---|
| 1 | This plan | done |
| 2 | Identity: radiographer role, imaging permissions | done |
| 3 | Radiology service: catalogue, orders, scheduling, accession numbers, contrast, acquisition status, reports, addenda; gateway route, compose, local scripts | done (images from the PACS come in step 5) |
| 4 | Clinical: imaging orders checked against the catalogue (reports are read from radiology by the consultation screen, step 6) | done |
| 5 | PACS gateway, Orthanc, worklist, simulated modality, OHIF | to do |
| 6 | Angular: radiology worklist, exam and reporting screen, consultation imaging panel; browser test | to do |

Later phases, each with its own plan: laboratory analysers (HL7 v2, ASTM),
ECG, ICU monitors, equipment management, telemedicine, AI assistance (always
decision support with a clinician's sign-off), and the UI redesign.
