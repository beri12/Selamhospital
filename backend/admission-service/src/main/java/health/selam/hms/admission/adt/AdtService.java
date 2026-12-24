package health.selam.hms.admission.adt;

import health.selam.hms.admission.adt.AdtDtos.AdmissionView;
import health.selam.hms.admission.adt.AdtDtos.BedView;
import health.selam.hms.admission.adt.AdtDtos.RequestView;
import health.selam.hms.admission.adt.AdtDtos.Stay;
import health.selam.hms.admission.adt.AdtDtos.WardView;
import health.selam.hms.admission.adt.AdtStore.Admission;
import health.selam.hms.admission.adt.AdtStore.Bed;
import health.selam.hms.admission.adt.AdtStore.Request;
import health.selam.hms.admission.adt.AdtStore.Ward;
import health.selam.hms.common.audit.Audited;
import health.selam.hms.common.error.ConflictException;
import health.selam.hms.common.error.DomainException;
import health.selam.hms.common.error.NotFoundException;
import health.selam.hms.common.facility.FacilityReferences;
import health.selam.hms.common.outbox.OutboxRecorder;
import health.selam.hms.common.patient.PatientDirectory;
import health.selam.hms.common.tenant.TenantContext;
import health.selam.hms.common.tenant.Workplace;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Admission, transfer and discharge.
 *
 * A doctor asks for the admission; a ward nurse (or bed manager) admits the
 * patient to a free bed. A bed holds one patient: its row is locked while it
 * is filled, and the database keeps one live assignment per bed and one per
 * admission. Discharge needs a signed summary, the bill cleared by billing
 * staff, and then the discharge; the bed goes to cleaning before anyone else.
 */
@Service
public class AdtService {

    static final String AGGREGATE = "admission";

    private final AdtStore store;
    private final PatientDirectory patients;
    private final FacilityReferences facilities;
    private final OutboxRecorder outbox;
    private final Clock clock;

    public AdtService(AdtStore store, PatientDirectory patients, FacilityReferences facilities, OutboxRecorder outbox,
                      Clock clock) {
        this.store = store;
        this.patients = patients;
        this.facilities = facilities;
        this.outbox = outbox;
        this.clock = clock;
    }

    // ----- wards

    @Transactional
    @Audited(action = "WARD_CREATE", resourceType = "ward")
    public WardView createWard(AdtDtos.WardRequest r) {
        TenantContext.Principal p = Workplace.require();
        facilities.requireOpen(p.organizationId(), p.facilityId(), "Wards cannot be set up there.");
        Ward w = new Ward(UUID.randomUUID(), p.organizationId(), p.facilityId(), r.name().trim(), r.wardType(),
                blank(r.floor()), true);
        try {
            store.insertWard(w, p.userId());
        } catch (DuplicateKeyException e) {
            throw new ConflictException("WARD_EXISTS", "There is already a ward with that name here.");
        }
        return ward(p, w);
    }

    @Transactional
    @Audited(action = "BED_CREATE", resourceType = "ward")
    public WardView addBed(UUID wardId, AdtDtos.BedRequest r) {
        TenantContext.Principal p = Workplace.require();
        Ward w = store.ward(p.organizationId(), p.facilityId(), wardId)
                .orElseThrow(() -> new NotFoundException("WARD_NOT_FOUND", "No such ward here."));
        try {
            store.insertBed(UUID.randomUUID(), w, r.label().trim().toUpperCase(), blank(r.bay()), p.userId(), now());
        } catch (DuplicateKeyException e) {
            throw new ConflictException("BED_EXISTS", "That ward already has a bed with that label.");
        }
        return ward(p, w);
    }

    /** The bed board: every ward here, its beds, and who is in them. */
    @Transactional(readOnly = true)
    public List<WardView> board() {
        TenantContext.Principal p = Workplace.require();
        List<Bed> beds = store.beds(p.organizationId(), p.facilityId());
        return store.wards(p.organizationId(), p.facilityId()).stream().map(w -> view(w, beds)).toList();
    }

    /** Cleaning done, a bed out of service, or back: never OCCUPIED, and never while someone lies in it. */
    @Transactional
    @Audited(action = "BED_STATUS", resourceType = "bed")
    public BedView bedStatus(UUID bedId, AdtDtos.BedStatusRequest r) {
        TenantContext.Principal p = Workplace.require();
        Bed bed = store.lockBed(p.organizationId(), p.facilityId(), bedId)
                .orElseThrow(() -> new NotFoundException("BED_NOT_FOUND", "No such bed here."));
        if (bed.occupant() != null) {
            throw new ConflictException("BED_OCCUPIED", "A patient is in this bed. Transfer or discharge them first.");
        }
        if (!"FREE".equals(r.status()) && (r.note() == null || r.note().isBlank())
                && !"CLEANING".equals(r.status())) {
            throw new DomainException("NOTE_REQUIRED", "Say why the bed is out of use.", HttpStatus.BAD_REQUEST);
        }
        store.bedStatus(bedId, r.status(), blank(r.note()), p.userId(), now());
        return bedView(store.bed(p.organizationId(), p.facilityId(), bedId).orElseThrow());
    }

    // ----- requests

    @Transactional
    @Audited(action = "ADMISSION_REQUEST", resourceType = "patient")
    public RequestView request(AdtDtos.RequestAdmission r) {
        TenantContext.Principal p = Workplace.require();
        facilities.requireOpen(p.organizationId(), p.facilityId(), "Patients cannot be admitted there.");
        patients.requireActive(r.patientId());
        Request req = new Request(UUID.randomUUID(), p.organizationId(), p.facilityId(), r.patientId(), r.encounterId(),
                r.wardType(), r.urgency(), r.reason().trim(), "WAITING", p.userId(), Workplace.signedInName(), now(),
                null);
        try {
            store.insertRequest(req);
        } catch (DuplicateKeyException e) {
            throw new ConflictException("REQUEST_WAITING", "This patient already has an admission request waiting.");
        }
        outbox.record(AGGREGATE, req.id(), "AdmissionRequested", 1, Map.of("requestId", req.id().toString(),
                "organizationId", req.organizationId().toString(), "facilityId", req.facilityId().toString(),
                "patientId", req.patientId().toString(), "wardType", req.wardType(), "urgency", req.urgency()),
                req.organizationId(), req.facilityId());
        return view(req);
    }

    @Transactional(readOnly = true)
    public List<RequestView> waiting() {
        TenantContext.Principal p = Workplace.require();
        return store.requests(p.organizationId(), p.facilityId(), "WAITING").stream().map(AdtService::view).toList();
    }

    @Transactional
    @Audited(action = "ADMISSION_REQUEST_CANCEL", resourceType = "admission_request")
    public RequestView cancel(UUID requestId, String reason) {
        TenantContext.Principal p = Workplace.require();
        Request req = waitingRequest(p, requestId);
        store.closeRequest(req.id(), "CANCELLED", p.userId(), now(), reason.trim());
        return view(store.lockRequest(p.organizationId(), p.facilityId(), requestId).orElseThrow());
    }

    // ----- admit, transfer, discharge

    @Transactional
    @Audited(action = "PATIENT_ADMIT", resourceType = "admission")
    public AdmissionView admit(AdtDtos.AdmitRequest r) {
        TenantContext.Principal p = Workplace.require();
        Request req = waitingRequest(p, r.requestId());
        patients.requireActive(req.patientId());
        Bed bed = freeBed(p, r.bedId());
        Instant at = now();
        String by = Workplace.signedInName();
        Admission a = new Admission(UUID.randomUUID(), p.organizationId(), p.facilityId(), req.patientId(), req.id(),
                req.encounterId(), "ADMITTED", r.admissionType(), at, by, req.requestedBy(), req.requestedByName(),
                req.reason(), null, null, null, null, null, null, null, null, null, null);
        try {
            store.insertAdmission(a, p.userId());
        } catch (DuplicateKeyException e) {
            throw new ConflictException("ALREADY_ADMITTED", "This patient is already admitted.");
        }
        occupy(a.id(), bed, p.userId(), by, at);
        store.closeRequest(req.id(), "ALLOCATED", p.userId(), at, null);
        Map<String, Object> event = ids(a);
        event.put("wardId", bed.wardId().toString());
        event.put("bedId", bed.id().toString());
        event.put("attendingDoctorId", a.attendingDoctorId().toString());
        event.put("admissionType", a.admissionType());
        event.put("admittedAt", at.toString());
        outbox.record(AGGREGATE, a.id(), "PatientAdmitted", 1, event, a.organizationId(), a.facilityId());
        return view(p, a.id());
    }

    @Transactional
    @Audited(action = "PATIENT_TRANSFER", resourceType = "admission")
    public AdmissionView transfer(UUID admissionId, AdtDtos.TransferRequest r) {
        TenantContext.Principal p = Workplace.require();
        Admission a = live(p, admissionId);
        Instant at = now();
        UUID from = store.release(a.id(), p.userId(), at)
                .orElseThrow(() -> new ConflictException("NO_BED", "This admission holds no bed."));
        if (from.equals(r.bedId())) {
            throw new ConflictException("SAME_BED", "The patient is already in that bed.");
        }
        Bed to = freeBed(p, r.bedId());
        String by = Workplace.signedInName();
        occupy(a.id(), to, p.userId(), by, at);
        store.bedStatus(from, "CLEANING", null, p.userId(), at);
        store.transfer(a.id(), from, to.id(), r.reason().trim(), p.userId(), by, at);
        Map<String, Object> event = ids(a);
        event.put("fromBedId", from.toString());
        event.put("toBedId", to.id().toString());
        event.put("wardId", to.wardId().toString());
        event.put("transferredAt", at.toString());
        outbox.record(AGGREGATE, a.id(), "PatientTransferred", 1, event, a.organizationId(), a.facilityId());
        return view(p, a.id());
    }

    @Transactional
    @Audited(action = "DISCHARGE_SUMMARY_SIGN", resourceType = "admission")
    public AdmissionView signSummary(UUID admissionId, String summary) {
        TenantContext.Principal p = Workplace.require();
        Admission a = live(p, admissionId);
        if (a.summarySignedAt() != null) {
            throw new ConflictException("SUMMARY_SIGNED", "The discharge summary is signed and kept as written.");
        }
        store.signSummary(a.id(), summary.trim(), p.userId(), Workplace.signedInName(), now());
        return view(p, a.id());
    }

    /**
     * Billing staff record that the patient's bill is settled, or a supervisor
     * that it is deferred. Bed days are not billed automatically yet, so this
     * is the cashier's or accountant's check, named and audited.
     */
    @Transactional
    @Audited(action = "DISCHARGE_FINANCIAL_CLEARANCE", resourceType = "admission")
    public AdmissionView clear(UUID admissionId, AdtDtos.ClearanceRequest r) {
        TenantContext.Principal p = Workplace.require();
        if ("DEFERRED".equals(r.basis()) && !holds("PERM_billing.approve")) {
            throw new DomainException("SUPERVISOR_REQUIRED",
                    "Only a billing supervisor can let a patient leave with the bill deferred.", HttpStatus.FORBIDDEN);
        }
        Admission a = live(p, admissionId);
        if (a.clearedAt() != null) {
            throw new ConflictException("ALREADY_CLEARED", "The bill was cleared already.");
        }
        store.clear(a.id(), r.basis(), r.reference().trim(), p.userId(), Workplace.signedInName(), now());
        return view(p, a.id());
    }

    @Transactional
    @Audited(action = "PATIENT_DISCHARGE", resourceType = "admission")
    public AdmissionView discharge(UUID admissionId, String destination) {
        TenantContext.Principal p = Workplace.require();
        Admission a = live(p, admissionId);
        if (a.summarySignedAt() == null) {
            throw new ConflictException("SUMMARY_REQUIRED", "The doctor must sign the discharge summary first.");
        }
        if (a.clearedAt() == null) {
            throw new ConflictException("CLEARANCE_REQUIRED", "Billing must clear the patient's bill first.");
        }
        Instant at = now();
        UUID bed = store.release(a.id(), p.userId(), at).orElse(null);
        if (bed != null) {
            store.bedStatus(bed, "CLEANING", null, p.userId(), at);
        }
        store.discharge(a.id(), destination, p.userId(), Workplace.signedInName(), at);
        Map<String, Object> event = ids(a);
        event.put("destination", destination);
        event.put("dischargedAt", at.toString());
        outbox.record(AGGREGATE, a.id(), "PatientDischarged", 1, event, a.organizationId(), a.facilityId());
        return view(p, a.id());
    }

    // ----- reads

    @Transactional(readOnly = true)
    @Audited(action = "ADMISSION_READ", resourceType = "admission")
    public AdmissionView get(UUID admissionId) {
        return view(Workplace.require(), admissionId);
    }

    @Transactional(readOnly = true)
    public List<AdmissionView> current() {
        TenantContext.Principal p = Workplace.require();
        return store.current(p.organizationId(), p.facilityId()).stream().map(a -> view(a)).toList();
    }

    @Transactional(readOnly = true)
    @Audited(action = "ADMISSION_READ", resourceType = "patient")
    public List<AdmissionView> ofPatient(UUID patientId) {
        TenantContext.Principal p = Workplace.require();
        patients.requireVisible(patientId);
        return store.ofPatient(p.organizationId(), p.facilityId(), patientId).stream().map(a -> view(a)).toList();
    }

    // ----- helpers

    private Request waitingRequest(TenantContext.Principal p, UUID id) {
        Request req = store.lockRequest(p.organizationId(), p.facilityId(), id)
                .orElseThrow(() -> new NotFoundException("REQUEST_NOT_FOUND", "No such admission request here."));
        if (!"WAITING".equals(req.status())) {
            throw new ConflictException("REQUEST_CLOSED", "That request is no longer waiting.");
        }
        return req;
    }

    private Bed freeBed(TenantContext.Principal p, UUID bedId) {
        Bed bed = store.lockBed(p.organizationId(), p.facilityId(), bedId)
                .orElseThrow(() -> new NotFoundException("BED_NOT_FOUND", "No such bed here."));
        if (!bed.wardActive()) {
            throw new ConflictException("WARD_CLOSED", "That ward is not taking patients.");
        }
        if (bed.occupant() != null || !"FREE".equals(bed.status())) {
            throw new ConflictException("BED_NOT_FREE", "That bed is not free (" + bed.status().toLowerCase()
                    .replace('_', ' ') + ").");
        }
        return bed;
    }

    private void occupy(UUID admissionId, Bed bed, UUID by, String byName, Instant at) {
        try {
            store.assign(admissionId, bed, by, byName, at);
        } catch (DuplicateKeyException e) {
            // The row lock makes this unreachable between two callers of this
            // service; the index is the last word if anything else writes.
            throw new ConflictException("BED_NOT_FREE", "That bed was just taken.");
        }
        store.bedStatus(bed.id(), "OCCUPIED", null, by, at);
    }

    private Admission live(TenantContext.Principal p, UUID id) {
        Admission a = store.lockAdmission(p.organizationId(), p.facilityId(), id)
                .orElseThrow(() -> new NotFoundException("ADMISSION_NOT_FOUND", "No such admission here."));
        if (!a.live()) {
            throw new ConflictException("DISCHARGED", "This patient has been discharged.");
        }
        return a;
    }

    private static boolean holds(String authority) {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getAuthorities().stream().anyMatch(g -> g.getAuthority().equals(authority));
    }

    private AdmissionView view(TenantContext.Principal p, UUID id) {
        return view(store.admission(p.organizationId(), p.facilityId(), id)
                .orElseThrow(() -> new NotFoundException("ADMISSION_NOT_FOUND", "No such admission here.")));
    }

    private AdmissionView view(Admission a) {
        List<Stay> stays = store.stays(a.id());
        Stay current = stays.stream().filter(s -> s.to() == null).findFirst().orElse(null);
        return new AdmissionView(a.id(), a.patientId(), a.requestId(), a.encounterId(), a.status(), a.admissionType(),
                a.admittedAt(), a.admittedByName(), a.attendingDoctorId(), a.attendingDoctorName(), a.reason(),
                current, stays, store.transfers(a.id()), a.dischargeSummary(), a.summarySignedByName(),
                a.summarySignedAt(), a.clearanceBasis(), a.clearanceReference(), a.clearedByName(), a.clearedAt(),
                a.dischargedAt(), a.dischargedByName(), a.destination());
    }

    private WardView ward(TenantContext.Principal p, Ward w) {
        return view(w, store.beds(p.organizationId(), p.facilityId()));
    }

    private static WardView view(Ward w, List<Bed> all) {
        List<BedView> beds = all.stream().filter(b -> b.wardId().equals(w.id())).map(AdtService::bedView).toList();
        int free = (int) beds.stream().filter(b -> "FREE".equals(b.status()) && b.occupant() == null).count();
        return new WardView(w.id(), w.name(), w.wardType(), w.floor(), w.active(), free, beds);
    }

    private static BedView bedView(Bed b) {
        return new BedView(b.id(), b.label(), b.bay(), b.status(), b.statusNote(), b.occupant());
    }

    private static RequestView view(Request r) {
        return new RequestView(r.id(), r.patientId(), r.encounterId(), r.wardType(), r.urgency(), r.reason(),
                r.status(), r.requestedBy(), r.requestedByName(), r.requestedAt(), r.cancelReason());
    }

    private static Map<String, Object> ids(Admission a) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("admissionId", a.id().toString());
        m.put("organizationId", a.organizationId().toString());
        m.put("facilityId", a.facilityId().toString());
        m.put("patientId", a.patientId().toString());
        return m;
    }

    private Instant now() {
        return clock.instant();
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
