package health.selam.hms.radiology.exams;

import health.selam.hms.common.audit.Audited;
import health.selam.hms.common.error.AccessDeniedDomainException;
import health.selam.hms.common.error.ConflictException;
import health.selam.hms.common.error.DomainException;
import health.selam.hms.common.error.NotFoundException;
import health.selam.hms.common.facility.FacilityReference;
import health.selam.hms.common.facility.FacilityReferences;
import health.selam.hms.common.outbox.OutboxRecorder;
import health.selam.hms.common.patient.PatientDirectory;
import health.selam.hms.common.patient.PatientDirectory.PatientDemographics;
import health.selam.hms.common.tenant.TenantContext;
import health.selam.hms.common.tenant.Workplace;
import health.selam.hms.radiology.RadiologyRules;
import health.selam.hms.radiology.catalogue.CatalogueDtos.ProcedureView;
import health.selam.hms.radiology.catalogue.CatalogueStore;
import health.selam.hms.radiology.exams.ExamDtos.AddendumRequest;
import health.selam.hms.radiology.exams.ExamDtos.ContrastRequest;
import health.selam.hms.radiology.exams.ExamDtos.ContrastView;
import health.selam.hms.radiology.exams.ExamDtos.DraftRequest;
import health.selam.hms.radiology.exams.ExamDtos.ExamView;
import health.selam.hms.radiology.exams.ExamDtos.IncomingOrder;
import health.selam.hms.radiology.exams.ExamDtos.ReportView;
import health.selam.hms.radiology.exams.ExamDtos.ScheduleRequest;
import health.selam.hms.radiology.exams.ExamDtos.WorklistRow;
import health.selam.hms.radiology.exams.ExamStore.ExamRow;
import health.selam.hms.radiology.exams.ExamStore.ReportRow;
import health.selam.hms.radiology.pacs.PacsGateway;
import health.selam.hms.radiology.pacs.PacsGateway.PacsUnavailable;
import health.selam.hms.radiology.pacs.PacsGateway.Study;
import health.selam.hms.radiology.pacs.PacsGateway.WorklistEntry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * An imaging examination from the doctor's order to the signed report:
 * REQUESTED, SCHEDULED (with an accession number), ARRIVED (identity
 * confirmed), IN_PROGRESS, COMPLETED, REPORTED. It can be cancelled, with a
 * reason, until the scan starts. A signed report is never changed: what comes
 * after is an addendum. Every step is audited, and the ones other services
 * act on go out as events on selam.radiology.
 */
@Service
public class ExamService {

    public static final String AGGREGATE = "radiology";
    private static final Logger log = LoggerFactory.getLogger(ExamService.class);
    private static final int LIST_LIMIT = 200;
    /** How far ahead an exam can be booked, and how far back a booking may be entered. */
    private static final Duration BOOK_AHEAD = Duration.ofDays(180);
    private static final Duration BOOK_BEHIND = Duration.ofHours(1);

    private final ExamStore store;
    private final CatalogueStore catalogue;
    private final PatientDirectory patients;
    private final FacilityReferences facilities;
    private final OutboxRecorder outbox;
    private final PacsGateway pacs;
    private final Clock clock;

    public ExamService(ExamStore store, CatalogueStore catalogue, PatientDirectory patients,
                       FacilityReferences facilities, OutboxRecorder outbox, PacsGateway pacs, Clock clock) {
        this.pacs = pacs;
        this.store = store;
        this.catalogue = catalogue;
        this.patients = patients;
        this.facilities = facilities;
        this.outbox = outbox;
        this.clock = clock;
    }

    // Arrival from the clinical service: no one is signed in.

    /**
     * Makes the exam for a clinical imaging order. One the department does not
     * offer is kept as REFUSED with the reason, so the doctor sees why.
     */
    @Transactional
    public void receive(IncomingOrder in) {
        Optional<ProcedureView> found = catalogue.byCode(in.organizationId(), in.procedureCode());
        boolean inserted;
        if (found.isEmpty()) {
            inserted = store.insert(UUID.randomUUID(), in, null, in.procedureCode(), null, null, "REFUSED",
                    "Radiology has no examination with the code " + in.procedureCode() + ".");
        } else if (!found.get().active()) {
            ProcedureView v = found.get();
            inserted = store.insert(UUID.randomUUID(), in, v.id(), v.name(), v.modality(), v.contrast(), "REFUSED",
                    v.name() + " is not offered at present.");
        } else {
            ProcedureView v = found.get();
            inserted = store.insert(UUID.randomUUID(), in, v.id(), v.name(), v.modality(), v.contrast(), "REQUESTED",
                    null);
        }
        if (!inserted) {
            log.info("Clinical order {} has already arrived; the repeat is ignored", in.clinicalOrderId());
        }
    }

    // Reading

    @Transactional(readOnly = true)
    @Audited(action = "IMAGING_WORKLIST_READ", resourceType = "imaging_exam")
    public List<WorklistRow> worklist(String stage) {
        TenantContext.Principal p = Workplace.require();
        boolean allowed = switch (stage) {
            case "requested", "scheduled", "in-progress" -> has("imaging.perform");
            case "to-report" -> has("imaging.report");
            case "reported" -> has("imaging.perform") || has("imaging.report");
            default -> throw invalid("UNKNOWN_STAGE",
                    "The stage is one of requested, scheduled, in-progress, to-report or reported.");
        };
        if (!allowed) {
            throw new AccessDeniedDomainException("Your role does not work on this part of the imaging list.");
        }
        Instant since = stage.equals("reported") ? now().minus(Duration.ofDays(2)) : null;
        List<ExamRow> rows = store.worklist(p.organizationId(), p.facilityId(), stage, since, LIST_LIMIT);
        Map<UUID, List<ReportView>> reports = stage.equals("to-report")
                ? store.reports(rows.stream().map(ExamRow::id).toList(), true) : Map.of();
        return rows.stream().map(e -> new WorklistRow(e.id(), e.patientId(), e.procedureCode(), e.procedureName(),
                e.modality(), e.priority(), e.status(), e.orderedAt(), e.orderedByName(), e.accessionNumber(),
                e.scheduledAt(), e.room(), !reports.getOrDefault(e.id(), List.of()).isEmpty())).toList();
    }

    @Transactional(readOnly = true)
    @Audited(action = "IMAGING_EXAMS_READ", resourceType = "imaging_exam")
    public List<ExamView> list(UUID encounterId, UUID patientId) {
        TenantContext.Principal p = Workplace.require();
        if ((encounterId == null) == (patientId == null)) {
            throw invalid("ONE_FILTER", "Give either an encounter or a patient.");
        }
        List<ExamRow> rows;
        if (encounterId != null) {
            rows = store.byEncounter(p.organizationId(), p.facilityId(), encounterId);
            rows.stream().map(ExamRow::patientId).distinct().forEach(patients::requireVisible);
        } else {
            patients.requireVisible(patientId);
            rows = store.byPatient(p.organizationId(), p.facilityId(), patientId, LIST_LIMIT);
        }
        return views(rows);
    }

    @Transactional(readOnly = true)
    @Audited(action = "IMAGING_EXAM_READ", resourceType = "imaging_exam")
    public ExamView get(UUID id) {
        TenantContext.Principal p = Workplace.require();
        ExamRow e = store.find(p.organizationId(), p.facilityId(), id).orElseThrow(ExamService::notFound);
        patients.requireVisible(e.patientId());
        return views(List.of(e)).get(0);
    }

    // The radiographer's steps

    /** Books the exam, or moves the booking. The accession number is given at the first booking and kept. */
    @Transactional
    @Audited(action = "IMAGING_EXAM_SCHEDULE", resourceType = "imaging_exam")
    public ExamView schedule(UUID id, ScheduleRequest r) {
        TenantContext.Principal p = Workplace.require();
        ExamRow e = locked(p, id);
        PatientDemographics who = null;
        if (pacs.configured()) {
            // The scanner labels the images with the patient's record number; the images are matched by it later.
            who = patients.requireActiveDemographics(e.patientId(), e.facilityId());
            if (who.mrn() == null) {
                throw new ConflictException("PATIENT_HAS_NO_MRN", "This patient has no record number at this "
                        + "branch, and the scanner needs one to label the images. Issue one at registration first.");
            }
        } else {
            patients.requireActive(e.patientId());
        }
        if (!e.status().equals("REQUESTED") && !e.status().equals("SCHEDULED")) {
            throw new ConflictException("NOT_SCHEDULABLE", "Only a requested or booked exam can be booked.");
        }
        Instant now = now();
        if (r.scheduledAt().isBefore(now.minus(BOOK_BEHIND)) || r.scheduledAt().isAfter(now.plus(BOOK_AHEAD))) {
            throw invalid("SCHEDULE_OUT_OF_RANGE", "Book from an hour ago up to 180 days ahead.");
        }
        FacilityReference f = facilities.requireOpen(p.organizationId(), p.facilityId(),
                "Exams cannot be booked there.");
        ZoneId zone = f.timeZone() == null ? ZoneOffset.UTC : ZoneId.of(f.timeZone());
        String accession = e.accessionNumber();
        if (accession == null) {
            int year = now.atZone(zone).getYear();
            accession = RadiologyRules.accession(f.code(), year, store.nextAccession(f.facilityId(), year));
        }
        store.schedule(e.id(), accession, r.scheduledAt().truncatedTo(ChronoUnit.MINUTES), r.room().strip(),
                r.stationAet(), who == null ? null : who.mrn(), p.userId(), Workplace.signedInName());
        if (pacs.writesWorklist()) {
            publishWorklist(store.find(p.organizationId(), p.facilityId(), id).orElseThrow(), who, zone);
        }
        ExamView v = reread(p, id);
        Map<String, Object> event = event(e, v);
        event.put("scheduledAt", v.scheduledAt().toString());
        event.put("room", v.room());
        event.put("rescheduled", e.status().equals("SCHEDULED"));
        outbox.record(AGGREGATE, e.id(), "ImagingExamScheduled", 1, event, e.organizationId(), e.facilityId());
        return v;
    }

    /** Writes the scanner's worklist entry again, after it failed or was changed at the PACS. */
    @Transactional
    @Audited(action = "IMAGING_WORKLIST_SEND", resourceType = "imaging_exam")
    public ExamView resendWorklist(UUID id) {
        TenantContext.Principal p = Workplace.require();
        ExamRow e = locked(p, id);
        if (!pacs.writesWorklist()) {
            throw new ConflictException("WORKLIST_OFF", "This service does not write the scanners' worklist; "
                    + "the PACS takes it from elsewhere.");
        }
        if (!e.status().equals("SCHEDULED") && !e.status().equals("ARRIVED")) {
            throw new ConflictException("NOT_SCHEDULED", "Only a booked exam that has not started is in the worklist.");
        }
        PatientDemographics who = patients.requireActiveDemographics(e.patientId(), e.facilityId());
        if (!Objects.equals(who.mrn(), e.pacsPatientId())) {
            throw new ConflictException("PATIENT_ID_CHANGED", "The patient's record number has changed since "
                    + "booking. Book the exam again so the scanner labels the images correctly.");
        }
        FacilityReference f = facilities.requireOpen(p.organizationId(), p.facilityId(),
                "Exams cannot be booked there.");
        publishWorklist(e, who, f.timeZone() == null ? ZoneOffset.UTC : ZoneId.of(f.timeZone()));
        return reread(p, id);
    }

    /**
     * Looks in the PACS for the images of this exam, by its accession number.
     * They are attached only when exactly one study carries the number and its
     * patient ID is this patient's record number. Anything else is recorded as
     * an issue to resolve, and nothing is attached.
     */
    @Transactional
    @Audited(action = "IMAGING_IMAGES_CHECK", resourceType = "imaging_exam")
    public ExamView checkImages(UUID id) {
        TenantContext.Principal p = Workplace.require();
        ExamRow e = locked(p, id);
        patients.requireVisible(e.patientId());
        if (!pacs.configured()) {
            throw new ConflictException("NO_PACS", "No PACS is connected to this service, so there are no images "
                    + "to look for.");
        }
        if (!List.of("IN_PROGRESS", "COMPLETED", "REPORTED").contains(e.status())) {
            throw new ConflictException("NOT_SCANNED", "Images are looked for once the scan has started.");
        }
        try {
            link(e);
        } catch (PacsUnavailable ex) {
            log.warn("PACS search for exam {} failed", e.id(), ex);
            throw pacsDown();
        }
        return reread(p, id);
    }

    /** The patient is here, and the radiographer has checked who they are against the record. */
    @Transactional
    @Audited(action = "IMAGING_EXAM_ARRIVE", resourceType = "imaging_exam")
    public ExamView arrive(UUID id) {
        TenantContext.Principal p = Workplace.require();
        ExamRow e = locked(p, id);
        patients.requireActive(e.patientId());
        requireStatus(e, "SCHEDULED", "NOT_SCHEDULED", "Only a booked exam can be marked as arrived.");
        store.step(e.id(), "ARRIVED", "arrived", p.userId(), Workplace.signedInName(), now());
        return reread(p, id);
    }

    @Transactional
    @Audited(action = "IMAGING_EXAM_START", resourceType = "imaging_exam")
    public ExamView start(UUID id) {
        TenantContext.Principal p = Workplace.require();
        ExamRow e = locked(p, id);
        patients.requireActive(e.patientId());
        requireStatus(e, "ARRIVED", "NOT_ARRIVED", "Mark the patient as arrived, with their identity checked, first.");
        store.step(e.id(), "IN_PROGRESS", "started", p.userId(), Workplace.signedInName(), now());
        return reread(p, id);
    }

    @Transactional
    @Audited(action = "IMAGING_CONTRAST_RECORD", resourceType = "imaging_exam")
    public ExamView recordContrast(UUID id, ContrastRequest r) {
        TenantContext.Principal p = Workplace.require();
        ExamRow e = locked(p, id);
        patients.requireVisible(e.patientId());
        if (!e.status().equals("ARRIVED") && !e.status().equals("IN_PROGRESS")) {
            throw new ConflictException("NOT_IN_ROOM", "Contrast is recorded while the patient is in the department.");
        }
        if ("NONE".equals(e.contrast())) {
            throw new ConflictException("NO_CONTRAST", e.procedureName() + " is done without contrast.");
        }
        if (!r.reaction().equals("NONE") && (r.reactionNotes() == null || r.reactionNotes().isBlank())) {
            throw invalid("REACTION_NOTES", "Describe the reaction and what was done.");
        }
        Instant now = now();
        Instant given = r.givenAt() == null ? now : r.givenAt().truncatedTo(ChronoUnit.MICROS);
        if (given.isAfter(now) || given.isBefore(now.minus(Duration.ofHours(12)))) {
            throw invalid("GIVEN_AT_OUT_OF_RANGE", "The time given is within the last 12 hours, and not ahead.");
        }
        store.insertContrast(UUID.randomUUID(), e.id(), r, given, p.userId(), Workplace.signedInName());
        if (!r.reaction().equals("NONE")) {
            Map<String, Object> event = event(e, null);
            event.put("reaction", r.reaction());
            event.put("agent", r.agent().strip());
            outbox.record(AGGREGATE, e.id(), "ContrastReactionRecorded", 1, event, e.organizationId(),
                    e.facilityId());
        }
        return reread(p, id);
    }

    /** The scan is done. An examination that needs contrast cannot be completed without a contrast record. */
    @Transactional
    @Audited(action = "IMAGING_EXAM_COMPLETE", resourceType = "imaging_exam")
    public ExamView complete(UUID id) {
        TenantContext.Principal p = Workplace.require();
        ExamRow e = locked(p, id);
        patients.requireVisible(e.patientId());
        requireStatus(e, "IN_PROGRESS", "NOT_IN_PROGRESS", "Only a started exam can be completed.");
        if ("REQUIRED".equals(e.contrast()) && !store.contrastGiven(e.id())) {
            throw new ConflictException("CONTRAST_NOT_RECORDED",
                    e.procedureName() + " needs contrast. Record what was given before completing.");
        }
        store.step(e.id(), "COMPLETED", "completed", p.userId(), Workplace.signedInName(), now());
        if (pacs.configured()) {
            try {
                link(store.find(p.organizationId(), p.facilityId(), id).orElseThrow());
            } catch (PacsUnavailable ex) {
                // Completing does not wait for the PACS; the images can be looked for again.
                log.warn("PACS search for exam {} failed at completion", e.id(), ex);
            }
        }
        ExamView v = reread(p, id);
        outbox.record(AGGREGATE, e.id(), "ImagingExamCompleted", 1, event(e, v), e.organizationId(), e.facilityId());
        return v;
    }

    /** Until the scan starts, by the department or the ordering side; the reason is kept. */
    @Transactional
    @Audited(action = "IMAGING_EXAM_CANCEL", resourceType = "imaging_exam")
    public ExamView cancel(UUID id, String reason) {
        TenantContext.Principal p = Workplace.require();
        ExamRow e = locked(p, id);
        patients.requireVisible(e.patientId());
        if (!List.of("REQUESTED", "SCHEDULED", "ARRIVED").contains(e.status())) {
            throw new ConflictException("NOT_CANCELLABLE", "An exam can be cancelled only before the scan starts.");
        }
        store.cancel(e.id(), reason.strip(), p.userId(), Workplace.signedInName(), now());
        if (pacs.writesWorklist() && e.worklistId() != null && !"REMOVED".equals(e.worklistStatus())) {
            try {
                pacs.deleteWorklist(e.worklistId());
                store.worklist(e.id(), e.worklistId(), "REMOVED", null);
            } catch (PacsUnavailable ex) {
                log.warn("Worklist entry {} of cancelled exam {} could not be removed", e.worklistId(), e.id(), ex);
                store.worklist(e.id(), e.worklistId(), "FAILED", "The cancelled exam is still in the scanner's "
                        + "worklist: the PACS could not be reached. Remove it there, or try cancelling's clean-up again.");
            }
        }
        ExamView v = reread(p, id);
        Map<String, Object> event = event(e, v);
        event.put("reason", v.cancelledReason());
        outbox.record(AGGREGATE, e.id(), "ImagingExamCancelled", 1, event, e.organizationId(), e.facilityId());
        return v;
    }

    // The radiologist's report

    @Transactional
    @Audited(action = "IMAGING_REPORT_DRAFT", resourceType = "imaging_exam")
    public ExamView draft(UUID id, DraftRequest r) {
        TenantContext.Principal p = Workplace.require();
        ExamRow e = locked(p, id);
        patients.requireVisible(e.patientId());
        requireStatus(e, "COMPLETED", "NOT_REPORTABLE", "A report is written once the scan is completed.");
        String findings = r.findings() == null || r.findings().isBlank() ? null : r.findings().strip();
        Optional<ReportRow> current = store.report(e.id());
        Instant now = now();
        if (current.isEmpty()) {
            if (r.version() != null) {
                throw new ConflictException("REPORT_CHANGED", "The draft you opened is no longer there. Open it again.");
            }
            store.insertReport(UUID.randomUUID(), e.id(), "REPORT", findings, r.impression().strip(), "DRAFT",
                    p.userId(), Workplace.signedInName(), now);
        } else {
            if (r.version() == null || !store.updateDraft(current.get().id(), findings, r.impression().strip(),
                    r.version(), p.userId(), Workplace.signedInName(), now)) {
                throw new ConflictException("REPORT_CHANGED",
                        "Someone else saved this draft since you opened it. Open it again.");
            }
        }
        return reread(p, id);
    }

    /** The radiologist signs the draft as it stands; from then on it is never changed. */
    @Transactional
    @Audited(action = "IMAGING_REPORT_SIGN", resourceType = "imaging_exam")
    public ExamView sign(UUID id, long version) {
        TenantContext.Principal p = Workplace.require();
        ExamRow e = locked(p, id);
        patients.requireVisible(e.patientId());
        requireStatus(e, "COMPLETED", "NOT_REPORTABLE", "Only a completed exam's report can be signed.");
        if (pacs.configured() && e.studyInstanceUid() == null) {
            throw new ConflictException("NO_IMAGES", "No images are attached to this exam. Look for them in the "
                    + "PACS, and resolve any issue shown, before signing.");
        }
        ReportRow report = store.report(e.id()).orElseThrow(() -> new ConflictException("NO_DRAFT",
                "Write the report before signing it."));
        if (report.version() != version) {
            throw new ConflictException("REPORT_CHANGED",
                    "The draft changed since you opened it. Read it again before signing.");
        }
        Instant now = now();
        store.sign(report.id(), p.userId(), Workplace.signedInName(), now);
        store.setStatus(e.id(), "REPORTED");
        ExamView v = reread(p, id);
        signed(e, v, report.id(), "REPORT", now, p.userId());
        return v;
    }

    /** After signing, anything more is an addendum, signed as it is written. */
    @Transactional
    @Audited(action = "IMAGING_REPORT_ADDENDUM", resourceType = "imaging_exam")
    public ExamView addendum(UUID id, AddendumRequest r) {
        TenantContext.Principal p = Workplace.require();
        ExamRow e = locked(p, id);
        patients.requireVisible(e.patientId());
        requireStatus(e, "REPORTED", "NOT_REPORTED", "An addendum follows a signed report.");
        UUID addendum = UUID.randomUUID();
        Instant now = now();
        store.insertReport(addendum, e.id(), "ADDENDUM", null, r.text().strip(), "SIGNED", p.userId(),
                Workplace.signedInName(), now);
        ExamView v = reread(p, id);
        signed(e, v, addendum, "ADDENDUM", now, p.userId());
        return v;
    }

    /** The ordering doctor has read the report, and any addendum since. */
    @Transactional
    @Audited(action = "IMAGING_REPORT_REVIEW", resourceType = "imaging_exam")
    public ExamView review(UUID id) {
        TenantContext.Principal p = Workplace.require();
        ExamRow e = locked(p, id);
        patients.requireVisible(e.patientId());
        requireStatus(e, "REPORTED", "NOT_REPORTED", "There is no signed report to review yet.");
        if (awaitingReview(e)) {
            store.review(e.id(), p.userId(), Workplace.signedInName(), now());
        }
        return reread(p, id);
    }

    // ---------------------------------------------------------------------------------------------

    private static final DateTimeFormatter DICOM_DATE = DateTimeFormatter.ofPattern("yyyyMMdd");
    private static final DateTimeFormatter DICOM_TIME = DateTimeFormatter.ofPattern("HHmmss");

    /** Replaces the exam's worklist entry. A failure is recorded on the exam, not thrown: the booking stands. */
    private void publishWorklist(ExamRow e, PatientDemographics who, ZoneId zone) {
        if (e.worklistId() != null && !"REMOVED".equals(e.worklistStatus())) {
            try {
                pacs.deleteWorklist(e.worklistId());
            } catch (PacsUnavailable ex) {
                log.warn("Old worklist entry {} of exam {} could not be removed", e.worklistId(), e.id(), ex);
                store.worklist(e.id(), e.worklistId(), "FAILED", "The PACS could not be reached to update the "
                        + "scanner's worklist; it still shows the earlier booking. Send it again shortly.");
                return;
            }
        }
        var at = e.scheduledAt().atZone(zone);
        WorklistEntry entry = new WorklistEntry(e.accessionNumber(), who.mrn(), dicomName(who),
                who.dateOfBirth() == null ? null : DICOM_DATE.format(who.dateOfBirth()), dicomSex(who.sex()),
                e.modality(), e.stationAet(), DICOM_DATE.format(at), DICOM_TIME.format(at), e.procedureName(),
                e.procedureCode(), e.orderedByName());
        try {
            store.worklist(e.id(), pacs.createWorklist(entry), "SENT", null);
        } catch (PacsUnavailable ex) {
            log.warn("Worklist entry for exam {} could not be written", e.id(), ex);
            store.worklist(e.id(), null, "FAILED", "The PACS could not be reached, so the scanner's worklist does "
                    + "not have this exam yet. Send it again shortly.");
        }
    }

    /** Searches the PACS and attaches the study, or records why not. */
    private void link(ExamRow e) {
        List<Study> found = pacs.studiesByAccession(e.accessionNumber());
        Instant now = now();
        if (found.isEmpty()) {
            store.images(e.id(), null, null, null, null, now);
            return;
        }
        if (found.size() > 1) {
            store.images(e.id(), null, null, null, found.size() + " studies in the PACS carry accession number "
                    + e.accessionNumber() + ", so none was attached. Ask the PACS administrator to correct them.", now);
            return;
        }
        Study s = found.get(0);
        if (e.studyInstanceUid() != null && !e.studyInstanceUid().equals(s.studyInstanceUid())) {
            store.images(e.id(), null, null, null, "The study in the PACS for this accession number is not the "
                    + "one attached earlier. Nothing was changed; ask the PACS administrator.", now);
            return;
        }
        if (!Objects.equals(s.patientId(), e.pacsPatientId())) {
            String issue = "The images carry patient ID " + s.patientId() + ", but this exam's patient has record "
                    + "number " + e.pacsPatientId() + ". They were not attached. Check the patient's identity, and "
                    + "have the images corrected in the PACS.";
            if (!issue.equals(e.imageIssue())) {
                Map<String, Object> event = event(e, null);
                event.put("expectedPatientId", e.pacsPatientId());
                event.put("imagesPatientId", s.patientId());
                event.put("studyInstanceUid", s.studyInstanceUid());
                outbox.record(AGGREGATE, e.id(), "ImagingPatientMismatch", 1, event, e.organizationId(),
                        e.facilityId());
            }
            store.images(e.id(), null, null, null, issue, now);
            return;
        }
        store.images(e.id(), s.studyInstanceUid(), s.seriesCount(), s.imageCount(), null, now);
    }

    /** DICOM person name: family^given^middle, without the separators DICOM reserves. */
    static String dicomName(PatientDemographics who) {
        return clean(who.lastName()) + "^" + clean(who.firstName()) + "^" + clean(who.middleName());
    }

    private static String clean(String part) {
        return part == null ? "" : part.replaceAll("[\\^=]", " ").strip();
    }

    static String dicomSex(String sex) {
        if (sex == null) {
            return "";
        }
        return switch (sex) {
            case "MALE" -> "M";
            case "FEMALE" -> "F";
            default -> "O";
        };
    }

    private static DomainException pacsDown() {
        return new DomainException("PACS_UNAVAILABLE", "The PACS cannot be reached right now. Try again shortly.",
                HttpStatus.SERVICE_UNAVAILABLE);
    }

    private void signed(ExamRow e, ExamView v, UUID reportId, String kind, Instant at, UUID by) {
        Map<String, Object> event = event(e, v);
        event.put("reportId", reportId.toString());
        event.put("kind", kind);
        event.put("signedAt", at.toString());
        event.put("signedBy", by.toString());
        event.put("signedByName", Workplace.signedInName());
        outbox.record(AGGREGATE, e.id(), "ImagingReportSigned", 1, event, e.organizationId(), e.facilityId());
    }

    /** What every radiology event carries. No findings: a reader with the right fetches the report. */
    private static Map<String, Object> event(ExamRow e, ExamView v) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("examId", e.id().toString());
        m.put("clinicalOrderId", e.clinicalOrderId().toString());
        m.put("encounterId", e.encounterId().toString());
        m.put("organizationId", e.organizationId().toString());
        m.put("facilityId", e.facilityId().toString());
        m.put("patientId", e.patientId().toString());
        m.put("procedureCode", e.procedureCode());
        m.put("procedureName", e.procedureName());
        m.put("modality", e.modality());
        m.put("accessionNumber", v == null ? e.accessionNumber() : v.accessionNumber());
        m.put("orderedBy", e.orderedBy().toString());
        return m;
    }

    private ExamRow locked(TenantContext.Principal p, UUID id) {
        return store.lock(p.organizationId(), p.facilityId(), id).orElseThrow(ExamService::notFound);
    }

    private static void requireStatus(ExamRow e, String status, String code, String message) {
        if (!e.status().equals(status)) {
            throw new ConflictException(code, message);
        }
    }

    private boolean awaitingReview(ExamRow e) {
        Instant last = store.lastSignedAt(e.id());
        return last != null && (e.reviewedAt() == null || e.reviewedAt().isBefore(last));
    }

    private ExamView reread(TenantContext.Principal p, UUID id) {
        return views(List.of(store.find(p.organizationId(), p.facilityId(), id).orElseThrow())).get(0);
    }

    /** Radiologists see drafts; everyone else sees signed reports only. */
    private List<ExamView> views(List<ExamRow> rows) {
        List<UUID> ids = rows.stream().map(ExamRow::id).toList();
        Map<UUID, List<ContrastView>> contrast = store.contrast(ids);
        Map<UUID, List<ReportView>> reports = store.reports(ids, has("imaging.report"));
        return rows.stream().map(e -> new ExamView(e.id(), e.clinicalOrderId(), e.encounterId(), e.patientId(),
                e.procedureCode(), e.procedureName(), e.modality(), e.contrast(), e.priority(), e.status(),
                e.refusedReason(), e.orderedAt(), e.orderedByName(), e.clinicalQuestion(), e.accessionNumber(), e.scheduledAt(), e.room(),
                e.scheduledByName(), e.arrivedAt(), e.arrivedByName(), e.startedAt(), e.startedByName(),
                e.completedAt(), e.completedByName(), e.studyInstanceUid(), e.seriesCount(), e.imageCount(),
                e.cancelledAt(), e.cancelledReason(), e.status().equals("REPORTED") && awaitingReview(e),
                e.reviewedByName(), e.reviewedAt(), e.pacsPatientId(), e.stationAet(), e.worklistStatus(),
                e.worklistError(), e.imageIssue(), e.imagesCheckedAt(), pacs.viewerUrl(e.studyInstanceUid()),
                pacs.configured(),
                contrast.getOrDefault(e.id(), List.of()),
                reports.getOrDefault(e.id(), List.of()))).toList();
    }

    static boolean has(String permission) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getAuthorities().stream()
                .anyMatch(a -> a.getAuthority().equals("PERM_" + permission));
    }

    private Instant now() {
        return Instant.now(clock).truncatedTo(ChronoUnit.MICROS);
    }

    private static NotFoundException notFound() {
        return new NotFoundException("IMAGING_EXAM_NOT_FOUND", "No imaging exam with that identifier here.");
    }

    private static DomainException invalid(String code, String message) {
        return new DomainException(code, message, HttpStatus.BAD_REQUEST);
    }
}
