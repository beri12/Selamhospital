package health.selam.hms.clinical.triage;

import health.selam.hms.clinical.domain.VitalSignRules;
import health.selam.hms.clinical.triage.TriageDtos.RecordTriageRequest;
import health.selam.hms.clinical.triage.TriageDtos.TriageView;
import health.selam.hms.clinical.triage.TriageDtos.Vitals;
import health.selam.hms.clinical.triage.TriageDtos.VitalView;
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
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Triage. The nurse records what the patient came with, the vital signs and
 * the triage level they chose. The service checks the measurements are
 * physically possible, flags them against adult reference bands as a display
 * aid, and never chooses or changes the level.
 */
@Service
public class TriageService {

    public static final String AGGREGATE = "triage";
    /** Adult reference bands are applied from this age; younger or unknown age, values are shown unflagged. */
    static final int ADULT_FROM_YEARS = 18;

    private final TriageStore store;
    private final PatientDirectory patients;
    private final FacilityReferences facilities;
    private final OutboxRecorder outbox;
    private final Clock clock;

    public TriageService(TriageStore store, PatientDirectory patients, FacilityReferences facilities,
                         OutboxRecorder outbox, Clock clock) {
        this.store = store;
        this.patients = patients;
        this.facilities = facilities;
        this.outbox = outbox;
        this.clock = clock;
    }

    @Transactional
    @Audited(action = "TRIAGE_RECORD", resourceType = "triage_assessment")
    public TriageView record(RecordTriageRequest r) {
        TenantContext.Principal p = workplace();
        facilities.requireOpen(p.organizationId(), p.facilityId(), "Patients cannot be triaged there.");
        PatientFacts patient = patients.requireActive(r.patientId());
        boolean adult = patient.ageYears() != null && patient.ageYears() >= ADULT_FROM_YEARS;
        List<VitalView> vitals = measurements(r.vitals(), adult);

        Instant now = Instant.now(clock).truncatedTo(ChronoUnit.MICROS);
        UUID id = UUID.randomUUID();
        store.insert(new TriageStore.NewAssessment(id, p.organizationId(), p.facilityId(), r.patientId(),
                r.ticketId(), r.appointmentId(), r.chiefComplaint().trim(), r.level(), r.painScore(),
                blankToNull(r.notes()), adult, p.userId(), signedInName(), now), vitals);

        // Identifiers and the level only: what the queue needs, and nothing of the complaint or the vitals.
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("assessmentId", id.toString());
        event.put("organizationId", p.organizationId().toString());
        event.put("facilityId", p.facilityId().toString());
        event.put("patientId", r.patientId().toString());
        event.put("ticketId", r.ticketId() == null ? null : r.ticketId().toString());
        event.put("appointmentId", r.appointmentId() == null ? null : r.appointmentId().toString());
        event.put("level", r.level());
        event.put("assessedAt", now.toString());
        outbox.record(AGGREGATE, r.patientId(), "TriageRecorded", 1, event);
        return store.find(p.organizationId(), p.facilityId(), id).orElseThrow();
    }

    /** The patient's assessments at this facility, newest first. */
    @Transactional(readOnly = true)
    @Audited(action = "TRIAGE_READ", resourceType = "patient")
    public List<TriageView> ofPatient(UUID patientId) {
        TenantContext.Principal p = workplace();
        patients.requireVisible(patientId);
        return store.ofPatient(p.organizationId(), p.facilityId(), patientId, 20);
    }

    @Transactional(readOnly = true)
    @Audited(action = "TRIAGE_READ", resourceType = "triage_assessment")
    public TriageView get(UUID id) {
        TenantContext.Principal p = workplace();
        TriageView t = store.find(p.organizationId(), p.facilityId(), id)
                .orElseThrow(() -> new NotFoundException("TRIAGE_NOT_FOUND", "No triage assessment with that identifier."));
        patients.requireVisible(t.patientId());
        return t;
    }

    static List<VitalView> measurements(Vitals v, boolean adult) {
        List<VitalView> out = new ArrayList<>();
        if (v == null) {
            return out;
        }
        if ((v.systolic() == null) != (v.diastolic() == null)) {
            throw invalid("BLOOD_PRESSURE_INCOMPLETE", "Record both the systolic and the diastolic pressure, or neither.");
        }
        if (v.systolic() != null && v.diastolic().compareTo(v.systolic()) >= 0) {
            throw invalid("BLOOD_PRESSURE_IMPLAUSIBLE", "The diastolic pressure must be lower than the systolic. "
                    + "Check the two numbers were not swapped.");
        }
        add(out, VitalKind.TEMPERATURE, v.temperature(), adult);
        add(out, VitalKind.PULSE, v.pulse(), adult);
        add(out, VitalKind.RESPIRATION, v.respiration(), adult);
        add(out, VitalKind.SYSTOLIC_BP, v.systolic(), adult);
        add(out, VitalKind.DIASTOLIC_BP, v.diastolic(), adult);
        add(out, VitalKind.OXYGEN_SATURATION, v.oxygenSaturation(), adult);
        add(out, VitalKind.WEIGHT, v.weight(), adult);
        add(out, VitalKind.HEIGHT, v.height(), adult);
        return out;
    }

    private static void add(List<VitalView> out, VitalKind kind, BigDecimal value, boolean adult) {
        if (value == null) {
            return;
        }
        if (!kind.plausible(value)) {
            throw invalid("VITAL_IMPLAUSIBLE", "A " + kind.name().toLowerCase().replace('_', ' ') + " of "
                    + value.toPlainString() + " " + kind.unit() + " is outside what can be measured ("
                    + kind.range() + "). Check the number.");
        }
        out.add(new VitalView(kind, value, kind.unit(), adult ? VitalSignRules.flagFor(kind.name(), value) : null));
    }

    private static TenantContext.Principal workplace() {
        TenantContext.Principal p = TenantContext.require();
        if (p.facilityId() == null) {
            throw new ConflictException("NO_FACILITY_SELECTED", "Choose the facility you are working at first.");
        }
        if (!TenantContext.canAccessFacility(p.facilityId())) {
            throw new AccessDeniedDomainException("You are not assigned to that facility.");
        }
        return p;
    }

    private static String signedInName() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth instanceof JwtAuthenticationToken jwt ? jwt.getToken().getClaimAsString("name") : null;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static DomainException invalid(String code, String message) {
        return new DomainException(code, message, HttpStatus.BAD_REQUEST);
    }
}
