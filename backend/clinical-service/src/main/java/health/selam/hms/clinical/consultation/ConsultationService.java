package health.selam.hms.clinical.consultation;

import health.selam.hms.common.tenant.Workplace;
import health.selam.hms.clinical.consultation.ConsultationDtos.AddendumRequest;
import health.selam.hms.clinical.consultation.ConsultationDtos.CancelRequest;
import health.selam.hms.clinical.consultation.ConsultationDtos.DiagnosisRequest;
import health.selam.hms.clinical.consultation.ConsultationDtos.EncounterSummary;
import health.selam.hms.clinical.consultation.ConsultationDtos.EncounterView;
import health.selam.hms.clinical.consultation.ConsultationDtos.NoteView;
import health.selam.hms.clinical.consultation.ConsultationDtos.RecentEncounter;
import health.selam.hms.clinical.consultation.ConsultationDtos.SaveNoteRequest;
import health.selam.hms.clinical.consultation.ConsultationDtos.SignRequest;
import health.selam.hms.clinical.consultation.ConsultationDtos.StartRequest;
import health.selam.hms.clinical.consultation.EncounterStore.EncounterRow;
import health.selam.hms.clinical.domain.EncounterStatus;
import health.selam.hms.clinical.domain.EncounterType;
import health.selam.hms.clinical.domain.NoteType;
import health.selam.hms.clinical.triage.TriageDtos.TriageView;
import health.selam.hms.clinical.triage.TriageDtos.VitalView;
import health.selam.hms.clinical.triage.TriageDtos.Vitals;
import health.selam.hms.clinical.triage.TriageService;
import health.selam.hms.clinical.triage.TriageStore;
import health.selam.hms.clinical.access.CareAccess;
import health.selam.hms.common.audit.Audited;
import health.selam.hms.common.error.AccessDeniedDomainException;
import health.selam.hms.common.error.ConflictException;
import health.selam.hms.common.error.DomainException;
import health.selam.hms.common.error.NotFoundException;
import health.selam.hms.common.facility.FacilityReferences;
import health.selam.hms.common.outbox.OutboxRecorder;
import health.selam.hms.common.patient.PatientDirectory;
import health.selam.hms.common.patient.PatientDirectory.PatientFacts;
import health.selam.hms.common.tenant.TenantContext;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The doctor's consultation. One encounter per queue ticket, holding the note
 * in sections, the diagnoses and any vital signs taken in the room. The doctor
 * who opened it signs it. After that it does not change: a later correction
 * or finding is an addendum.
 *
 * <p>Every read and write is limited to the facility the user is working at,
 * and the patient service is asked, with the user's own token, whether they
 * may see the patient.
 */
@Service
public class ConsultationService {

    public static final String AGGREGATE = "clinical";
    /** Sections a consultation note is written in. Other note types belong to other workflows. */
    static final Set<NoteType> SECTIONS = Set.of(NoteType.HISTORY, NoteType.EXAMINATION, NoteType.ASSESSMENT,
            NoteType.PLAN, NoteType.NURSING);

    /**
     * The shape of a code, not whether it exists: no code list is shipped.
     * ICD-11 stem codes are four characters with an optional extension after a
     * dot, never using the letters I or O; ICD-10 codes are a letter, two
     * digits and an optional extension.
     */
    private static final Map<String, Pattern> CODE_SHAPES = Map.of(
            "ICD-11", Pattern.compile("[0-9A-HJ-NP-Z][A-HJ-NP-Z][0-9][0-9A-HJ-NP-Z](\\.[0-9A-HJ-NP-Z]{1,2})?"),
            "ICD-10", Pattern.compile("[A-Z][0-9][0-9A-Z](\\.[0-9A-Z]{1,4})?"));

    private final EncounterStore store;
    private final TriageStore triage;
    private final PatientDirectory patients;
    private final FacilityReferences facilities;
    private final OutboxRecorder outbox;
    private final Clock clock;
    private final CareAccess care;

    public ConsultationService(EncounterStore store, TriageStore triage, PatientDirectory patients,
                               FacilityReferences facilities, OutboxRecorder outbox, Clock clock, CareAccess care) {
        this.care = care;
        this.store = store;
        this.triage = triage;
        this.patients = patients;
        this.facilities = facilities;
        this.outbox = outbox;
        this.clock = clock;
    }

    public record Started(EncounterView encounter, boolean created) {}

    /**
     * Opening the consultation for a patient. With a ticket that already has
     * one, that one is returned, so pressing the button twice, or two doctors
     * pressing it, never starts two.
     */
    @Transactional
    @Audited(action = "ENCOUNTER_START", resourceType = "encounter")
    public Started start(StartRequest r) {
        TenantContext.Principal p = Workplace.require();
        if (r.ticketId() != null) {
            var existing = store.byTicket(p.organizationId(), r.ticketId());
            if (existing.isPresent()) {
                return new Started(reopen(p, existing.get(), r.patientId()), false);
            }
        }
        facilities.requireOpen(p.organizationId(), p.facilityId(), "Consultations cannot be started there.");
        patients.requireActive(r.patientId());
        // A consultation is started for a patient attending here, or by
        // someone already caring for them; otherwise only after break-glass.
        care.require(r.patientId());
        if (store.openFor(p.organizationId(), p.facilityId(), r.patientId()).isPresent()) {
            throw new ConflictException("ENCOUNTER_OPEN", "This patient already has an open consultation here. "
                    + "Open it from the patient's consultations, then sign or cancel it.");
        }
        UUID triageId = r.ticketId() == null ? null
                : store.triageForTicket(p.organizationId(), p.facilityId(), r.patientId(), r.ticketId()).orElse(null);
        Instant now = now();
        EncounterRow row = new EncounterRow(UUID.randomUUID(), p.organizationId(), p.facilityId(), r.patientId(),
                r.ticketId(), r.appointmentId(), triageId,
                r.encounterType() == null ? EncounterType.OUTPATIENT : r.encounterType(), EncounterStatus.IN_PROGRESS,
                p.userId(), Workplace.signedInName(), now, null, null, null, null);
        if (!store.insert(row)) {
            // Someone opened it at the same moment. Their encounter is the one.
            if (r.ticketId() != null) {
                var theirs = store.byTicket(p.organizationId(), r.ticketId());
                if (theirs.isPresent()) {
                    return new Started(reopen(p, theirs.get(), r.patientId()), false);
                }
            }
            throw new ConflictException("ENCOUNTER_OPEN", "This patient already has an open consultation here.");
        }
        Map<String, Object> event = ids(row);
        event.put("ticketId", text(row.ticketId()));
        event.put("appointmentId", text(row.appointmentId()));
        event.put("encounterType", row.type().name());
        event.put("clinicianId", row.clinicianId().toString());
        event.put("startedAt", now.toString());
        outbox.record(AGGREGATE, row.id(), "EncounterStarted", 1, event);
        return new Started(view(row), true);
    }

    private EncounterView reopen(TenantContext.Principal p, EncounterRow existing, UUID patientId) {
        if (!existing.patientId().equals(patientId)) {
            throw new ConflictException("TICKET_OTHER_PATIENT",
                    "That queue ticket already has a consultation for a different patient.");
        }
        if (!existing.facilityId().equals(p.facilityId())) {
            throw new NotFoundException("ENCOUNTER_NOT_FOUND", "No consultation with that identifier here.");
        }
        patients.requireVisible(patientId);
        return view(existing);
    }

    @Transactional(readOnly = true)
    @Audited(action = "ENCOUNTER_READ", resourceType = "encounter")
    public EncounterView get(UUID id) {
        TenantContext.Principal p = Workplace.require();
        EncounterRow e = visible(p, store.find(p.organizationId(), p.facilityId(), id));
        care.require(e.patientId());
        return view(e);
    }

    @Transactional(readOnly = true)
    @Audited(action = "ENCOUNTER_READ", resourceType = "patient")
    public List<EncounterSummary> ofPatient(UUID patientId) {
        TenantContext.Principal p = Workplace.require();
        patients.requireVisible(patientId);
        care.require(patientId);
        return store.ofPatient(p.organizationId(), p.facilityId(), patientId, 20);
    }

    @Transactional(readOnly = true)
    public List<RecentEncounter> mine() {
        TenantContext.Principal p = Workplace.require();
        return store.ofClinician(p.organizationId(), p.facilityId(), p.userId(), 20);
    }

    @Transactional(readOnly = true)
    @Audited(action = "ENCOUNTER_READ", resourceType = "encounter")
    public List<NoteView> sectionVersions(UUID id, NoteType section) {
        TenantContext.Principal p = Workplace.require();
        EncounterRow e = visible(p, store.find(p.organizationId(), p.facilityId(), id));
        care.require(e.patientId());
        return store.sectionVersions(e.id(), section);
    }

    /**
     * Saving a section writes a new version that points at the one it
     * replaces. If the writer was not looking at the latest version, the save
     * is refused, so nobody's text is silently overwritten.
     */
    @Transactional
    @Audited(action = "ENCOUNTER_NOTE", resourceType = "encounter")
    public EncounterView saveNote(UUID id, SaveNoteRequest r) {
        TenantContext.Principal p = Workplace.require();
        EncounterRow e = open(p, id);
        if (!SECTIONS.contains(r.section())) {
            throw invalid("NOTE_SECTION_NOT_ALLOWED", "A consultation note has history, examination, assessment, "
                    + "plan and nursing sections. Use an addendum once the consultation is signed.");
        }
        var current = store.currentSection(e.id(), r.section());
        UUID currentId = current.map(NoteView::id).orElse(null);
        if (r.replaces() == null ? currentId != null : !r.replaces().equals(currentId)) {
            throw noteChanged();
        }
        String content = r.content().strip();
        if (current.isPresent() && current.get().content().equals(content)) {
            return view(e);
        }
        if (!store.insertNote(new EncounterStore.NewNote(UUID.randomUUID(), e.id(), p.organizationId(), r.section(),
                content, current.map(n -> n.version() + 1).orElse(1), currentId, p.userId(),
                Workplace.signedInName(), now()))) {
            throw noteChanged();
        }
        return view(e);
    }

    @Transactional
    @Audited(action = "ENCOUNTER_VITALS", resourceType = "encounter")
    public EncounterView recordVitals(UUID id, Vitals vitals) {
        TenantContext.Principal p = Workplace.require();
        EncounterRow e = open(p, id);
        PatientFacts patient = patients.requireActive(e.patientId());
        boolean adult = patient.ageYears() != null && patient.ageYears() >= TriageService.ADULT_FROM_YEARS;
        List<VitalView> measured = TriageService.measurements(vitals, adult);
        if (measured.isEmpty()) {
            throw invalid("NO_VITALS", "Enter at least one measurement.");
        }
        Instant now = now();
        for (VitalView v : measured) {
            store.insertVital(e.id(), e.patientId(), p.organizationId(), v, p.userId(), now);
        }
        return view(e);
    }

    @Transactional
    @Audited(action = "DIAGNOSIS_RECORD", resourceType = "encounter")
    public EncounterView addDiagnosis(UUID id, DiagnosisRequest r) {
        TenantContext.Principal p = Workplace.require();
        EncounterRow e = open(p, id);
        String code = r.code().strip().toUpperCase(Locale.ROOT);
        if (!CODE_SHAPES.get(r.codingSystem()).matcher(code).matches()) {
            throw invalid("DIAGNOSIS_CODE_SHAPE", code + " is not shaped like an " + r.codingSystem()
                    + " code. Check the code, or the coding system chosen.");
        }
        boolean duplicate = store.diagnoses(e.id()).stream()
                .anyMatch(d -> d.withdrawnAt() == null && d.code().equals(code) && d.codingSystem().equals(r.codingSystem()));
        if (duplicate) {
            throw new ConflictException("DIAGNOSIS_DUPLICATE", code + " is already recorded on this consultation.");
        }
        if (!store.insertDiagnosis(UUID.randomUUID(), e.id(), p.organizationId(), r.codingSystem(), code,
                r.name().strip(), r.rank(), p.userId(), Workplace.signedInName(), now())) {
            throw new ConflictException("PRIMARY_DIAGNOSIS_EXISTS", "There is already a primary diagnosis. "
                    + "Record this one as secondary, or withdraw the primary first.");
        }
        return view(e);
    }

    @Transactional
    @Audited(action = "DIAGNOSIS_WITHDRAW", resourceType = "encounter")
    public EncounterView withdrawDiagnosis(UUID id, UUID diagnosisId) {
        TenantContext.Principal p = Workplace.require();
        EncounterRow e = open(p, id);
        if (!store.withdrawDiagnosis(e.id(), diagnosisId, p.userId(), now())) {
            throw new NotFoundException("DIAGNOSIS_NOT_FOUND", "No recorded diagnosis with that identifier here.");
        }
        return view(e);
    }

    /**
     * Signing. Only the doctor who opened the consultation signs it, after
     * saying so explicitly, and only with a primary diagnosis recorded.
     */
    @Transactional
    @Audited(action = "ENCOUNTER_SIGN", resourceType = "encounter")
    public EncounterView sign(UUID id, SignRequest r) {
        TenantContext.Principal p = Workplace.require();
        EncounterRow e = open(p, id);
        if (!Boolean.TRUE.equals(r.confirmed())) {
            throw invalid("SIGN_NOT_CONFIRMED", "Confirm that the consultation is complete and correct before signing.");
        }
        requireOwnEncounter(p, e, "sign");
        boolean hasPrimary = store.diagnoses(e.id()).stream()
                .anyMatch(d -> d.withdrawnAt() == null && "PRIMARY".equals(d.rank()));
        if (!hasPrimary) {
            throw new ConflictException("DIAGNOSIS_REQUIRED", "Record a primary diagnosis before signing.");
        }
        Instant now = now();
        store.sign(e.id(), p.userId(), Workplace.signedInName(), now);
        Map<String, Object> event = ids(e);
        event.put("ticketId", text(e.ticketId()));
        event.put("appointmentId", text(e.appointmentId()));
        event.put("signedBy", p.userId().toString());
        event.put("signedAt", now.toString());
        outbox.record(AGGREGATE, e.id(), "EncounterSigned", 1, event);
        return view(store.find(p.organizationId(), p.facilityId(), e.id()).orElseThrow());
    }

    /** Cancelling keeps everything written; the consultation is only closed, with the reason. */
    @Transactional
    @Audited(action = "ENCOUNTER_CANCEL", resourceType = "encounter")
    public EncounterView cancel(UUID id, CancelRequest r) {
        TenantContext.Principal p = Workplace.require();
        EncounterRow e = open(p, id);
        requireOwnEncounter(p, e, "cancel");
        Instant now = now();
        store.cancel(e.id(), p.userId(), r.reason().strip(), now);
        Map<String, Object> event = ids(e);
        event.put("ticketId", text(e.ticketId()));
        event.put("cancelledAt", now.toString());
        outbox.record(AGGREGATE, e.id(), "EncounterCancelled", 1, event);
        return view(store.find(p.organizationId(), p.facilityId(), e.id()).orElseThrow());
    }

    @Transactional
    @Audited(action = "ENCOUNTER_ADDENDUM", resourceType = "encounter")
    public EncounterView addendum(UUID id, AddendumRequest r) {
        TenantContext.Principal p = Workplace.require();
        EncounterRow e = visible(p, store.lock(p.organizationId(), p.facilityId(), id));
        if (e.status() != EncounterStatus.SIGNED) {
            throw new ConflictException("ENCOUNTER_NOT_SIGNED", e.status() == EncounterStatus.IN_PROGRESS
                    ? "The consultation is still open. Edit the note itself."
                    : "This consultation was cancelled and takes no more entries.");
        }
        store.insertNote(new EncounterStore.NewNote(UUID.randomUUID(), e.id(), p.organizationId(), NoteType.ADDENDUM,
                r.content().strip(), 1, null, p.userId(), Workplace.signedInName(), now()));
        return view(e);
    }

    /** The encounter, held for this transaction, if it is open and the user may see its patient. */
    private EncounterRow open(TenantContext.Principal p, UUID id) {
        EncounterRow e = visible(p, store.lock(p.organizationId(), p.facilityId(), id));
        if (e.status() == EncounterStatus.SIGNED) {
            throw new ConflictException("ENCOUNTER_SIGNED", "This consultation is signed. Add an addendum instead.");
        }
        if (e.status() == EncounterStatus.CANCELLED) {
            throw new ConflictException("ENCOUNTER_CANCELLED", "This consultation was cancelled.");
        }
        return e;
    }

    private EncounterRow visible(TenantContext.Principal p, java.util.Optional<EncounterRow> found) {
        EncounterRow e = found.orElseThrow(() ->
                new NotFoundException("ENCOUNTER_NOT_FOUND", "No consultation with that identifier here."));
        patients.requireVisible(e.patientId());
        return e;
    }

    private static void requireOwnEncounter(TenantContext.Principal p, EncounterRow e, String action) {
        if (!e.clinicianId().equals(p.userId())) {
            throw new AccessDeniedDomainException("Only " + (e.clinicianName() == null ? "the doctor who opened it"
                    : e.clinicianName()) + " can " + action + " this consultation.");
        }
    }

    private EncounterView view(EncounterRow e) {
        TriageView t = e.triageId() == null ? null
                : triage.find(e.organizationId(), e.facilityId(), e.triageId()).orElse(null);
        return new EncounterView(e.id(), e.patientId(), e.ticketId(), e.appointmentId(), e.type(), e.status(),
                e.clinicianId(), e.clinicianName(), e.startedAt(), e.signedAt(), e.signedByName(), e.cancelledAt(),
                e.cancelReason(), t, store.currentNotes(e.id()), store.addenda(e.id()), store.diagnoses(e.id()),
                store.vitals(e.id()));
    }

    /** Identifiers only. What was said, found or decided stays in this service. */
    private static Map<String, Object> ids(EncounterRow e) {
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("encounterId", e.id().toString());
        event.put("organizationId", e.organizationId().toString());
        event.put("facilityId", e.facilityId().toString());
        event.put("patientId", e.patientId().toString());
        return event;
    }

    private Instant now() {
        return Instant.now(clock).truncatedTo(ChronoUnit.MICROS);
    }

    private static String text(UUID id) {
        return id == null ? null : id.toString();
    }

    private static ConflictException noteChanged() {
        return new ConflictException("NOTE_CHANGED", "Someone saved this section after you opened it. "
                + "Copy your text, reload the consultation and add it to theirs.");
    }

    private static DomainException invalid(String code, String message) {
        return new DomainException(code, message, HttpStatus.BAD_REQUEST);
    }
}
