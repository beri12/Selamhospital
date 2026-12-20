package health.selam.hms.clinical.nursing;

import health.selam.hms.clinical.access.CareAccess;
import health.selam.hms.clinical.nursing.NursingDtos.AdministrationRequest;
import health.selam.hms.clinical.nursing.NursingDtos.AdministrationView;
import health.selam.hms.clinical.nursing.NursingDtos.Inpatient;
import health.selam.hms.clinical.nursing.NursingDtos.MarLine;
import health.selam.hms.clinical.nursing.NursingDtos.ObservationRequest;
import health.selam.hms.clinical.nursing.NursingDtos.ObservationView;
import health.selam.hms.clinical.nursing.NursingStore.MedicationOrder;
import health.selam.hms.clinical.nursing.NursingStore.Stay;
import health.selam.hms.clinical.orders.PrescribingSafetyService;
import health.selam.hms.clinical.orders.PrescribingSafetyService.SafetyVerdict;
import health.selam.hms.common.audit.Audited;
import health.selam.hms.common.error.ConflictException;
import health.selam.hms.common.error.DomainException;
import health.selam.hms.common.error.NotFoundException;
import health.selam.hms.common.outbox.OutboxRecorder;
import health.selam.hms.common.tenant.TenantContext;
import health.selam.hms.common.tenant.Workplace;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Ward nursing: observations scored for early warning, and the medication
 * administration record. Both are for patients admitted at the nurse's
 * facility, and both pass the care-relationship check. Entries are kept as
 * written; a wrong one is marked entered in error with a reason.
 *
 * A dose is refused, unless a reason is written, when the patient has an
 * allergy that blocks the medicine's class, or when the same order was given
 * within the last hour. A controlled medicine is recorded as awaiting a
 * witness until a second nurse, signed in themselves, confirms it. A dose sent
 * twice with the same key (an offline replay) is the same dose.
 */
@Service
public class NursingService {

    static final String AGGREGATE = "nursing";
    static final Duration REPEAT_WINDOW = Duration.ofMinutes(60);
    static final Duration WITNESS_WINDOW = Duration.ofMinutes(60);
    static final Duration BACK_TIME = Duration.ofHours(12);
    static final Duration FUTURE_SLACK = Duration.ofMinutes(5);
    static final Duration CHART_DAYS = Duration.ofDays(7);

    private final NursingStore store;
    private final CareAccess care;
    private final PrescribingSafetyService safety;
    private final OutboxRecorder outbox;
    private final Clock clock;

    public NursingService(NursingStore store, CareAccess care, PrescribingSafetyService safety, OutboxRecorder outbox,
                          Clock clock) {
        this.store = store;
        this.care = care;
        this.safety = safety;
        this.outbox = outbox;
        this.clock = clock;
    }

    // ----- observations

    @Transactional
    @Audited(action = "OBSERVATION_RECORD", resourceType = "patient")
    public ObservationView record(UUID patientId, ObservationRequest r) {
        TenantContext.Principal p = Workplace.require();
        care.require(patientId);
        Stay stay = admitted(p, patientId);
        Instant now = clock.instant();
        inWindow(r.observedAt(), now, "observedAt");
        if (r.oxygenSaturation() != null && r.onOxygen() == null) {
            throw bad("OXYGEN_REQUIRED", "Say whether the patient is on oxygen or air with the saturation.");
        }
        EarlyWarning.Result ews = EarlyWarning.score(r.respiratoryRate(), r.oxygenSaturation(), r.onOxygen(),
                r.systolicBp(), r.heartRate(), r.consciousness(), r.temperature());
        if (ews.risk() == EarlyWarning.Risk.INCOMPLETE && r.respiratoryRate() == null && r.oxygenSaturation() == null
                && r.systolicBp() == null && r.heartRate() == null && r.consciousness() == null
                && r.temperature() == null && r.painScore() == null) {
            throw bad("NOTHING_OBSERVED", "Enter at least one observation.");
        }
        UUID id = UUID.randomUUID();
        store.insertObservation(id, p.organizationId(), p.facilityId(), patientId, stay.admissionId(), r, ews,
                p.userId(), Workplace.signedInName(), now);
        Map<String, Object> event = ids(p, patientId, stay.admissionId());
        event.put("observationId", id.toString());
        event.put("observedAt", r.observedAt().toString());
        event.put("risk", ews.risk().name());
        if (ews.score() != null) {
            event.put("score", ews.score());
        }
        outbox.record(AGGREGATE, id, "ObservationRecorded", 1, event, p.organizationId(), p.facilityId());
        return store.observations(p.organizationId(), p.facilityId(), patientId, r.observedAt()).stream()
                .filter(o -> o.id().equals(id)).findFirst().orElseThrow();
    }

    @Transactional(readOnly = true)
    @Audited(action = "OBSERVATION_READ", resourceType = "patient")
    public List<ObservationView> chart(UUID patientId) {
        TenantContext.Principal p = Workplace.require();
        care.require(patientId);
        return store.observations(p.organizationId(), p.facilityId(), patientId, clock.instant().minus(CHART_DAYS));
    }

    @Transactional
    @Audited(action = "OBSERVATION_ENTERED_IN_ERROR", resourceType = "observation")
    public ObservationView observationInError(UUID id, String reason) {
        TenantContext.Principal p = Workplace.require();
        ObservationView o = store.observation(p.organizationId(), p.facilityId(), id)
                .orElseThrow(() -> new NotFoundException("OBSERVATION_NOT_FOUND", "No such observation here."));
        care.require(o.patientId());
        if (o.errorMarkedAt() != null) {
            throw new ConflictException("ALREADY_IN_ERROR", "This entry is already marked entered in error.");
        }
        store.observationInError(id, reason.trim(), p.userId(), Workplace.signedInName(), clock.instant());
        return store.observation(p.organizationId(), p.facilityId(), id).orElseThrow();
    }

    // ----- medication administration record

    @Transactional(readOnly = true)
    @Audited(action = "MAR_READ", resourceType = "patient")
    public List<MarLine> mar(UUID patientId) {
        TenantContext.Principal p = Workplace.require();
        care.require(patientId);
        Stay stay = admitted(p, patientId);
        Instant now = clock.instant();
        return store.medicationOrders(p.organizationId(), p.facilityId(), patientId, stay.startedAt()).stream()
                .filter(o -> o.activeAt(now))
                .map(o -> line(p, o))
                .toList();
    }

    @Transactional
    @Audited(action = "MEDICATION_ADMINISTER", resourceType = "patient")
    public AdministrationView administer(UUID patientId, AdministrationRequest r) {
        TenantContext.Principal p = Workplace.require();
        // An offline replay of a dose already recorded is that dose, not a second one.
        var existing = store.byKey(p.organizationId(), r.idempotencyKey());
        if (existing.isPresent()) {
            return replay(p, existing.get(), r);
        }
        care.require(patientId);
        Stay stay = admitted(p, patientId);
        MedicationOrder order = store.lockOrder(p.organizationId(), p.facilityId(), r.orderId())
                .filter(o -> o.patientId().equals(patientId))
                .orElseThrow(() -> new NotFoundException("ORDER_NOT_FOUND", "No such medication order for this patient."));
        Instant now = clock.instant();
        if (!order.activeAt(now) || order.orderedAt().isBefore(stay.startedAt())) {
            throw new ConflictException("ORDER_NOT_ACTIVE", "This order is not active for the current stay.");
        }
        inWindow(r.administeredAt(), now, "administeredAt");
        boolean given = "GIVEN".equals(r.outcome());
        if (given) {
            SafetyVerdict verdict = safety.check(patientId, p.organizationId(), order.name(), order.drugClass());
            if (verdict.blocked() && length(r.allergyOverride()) < 10) {
                throw new ConflictException("ALLERGY_OVERRIDE_REQUIRED", verdict.message()
                        + " Write why it is given anyway, in at least ten characters, or do not give it.");
            }
            var last = store.lastGiven(order.id());
            if (last.isPresent() && Duration.between(last.get(), r.administeredAt()).abs().compareTo(REPEAT_WINDOW) < 0
                    && length(r.repeatReason()) < 5) {
                throw new ConflictException("RECENTLY_GIVEN",
                        "This order was given less than an hour ago. Check the record; write why if it is due again.");
            }
        } else {
            if (r.notGivenReason() == null) {
                throw bad("NOT_GIVEN_REASON_REQUIRED", "Say why the dose was not given.");
            }
            if ("OTHER".equals(r.notGivenReason()) && length(r.note()) < 5) {
                throw bad("NOTE_REQUIRED", "Describe the reason the dose was not given.");
            }
        }
        String status = given && order.controlled() ? "AWAITING_WITNESS" : "RECORDED";
        UUID id = UUID.randomUUID();
        try {
            store.insertAdministration(id, p.organizationId(), p.facilityId(), patientId, stay.admissionId(), order,
                    r, status, p.userId(), Workplace.signedInName(), now);
        } catch (DuplicateKeyException race) {
            return replay(p, store.byKey(p.organizationId(), r.idempotencyKey()).orElseThrow(), r);
        }
        Map<String, Object> event = ids(p, patientId, stay.admissionId());
        event.put("administrationId", id.toString());
        event.put("orderId", order.id().toString());
        event.put("medicineCode", order.code());
        event.put("outcome", r.outcome());
        event.put("administeredAt", r.administeredAt().toString());
        outbox.record(AGGREGATE, id, "MedicationAdministered", 1, event, p.organizationId(), p.facilityId());
        return store.administration(id).orElseThrow();
    }

    /** A second nurse, signed in themselves, confirms a controlled dose they saw given. */
    @Transactional
    @Audited(action = "MEDICATION_WITNESS", resourceType = "medication_administration")
    public AdministrationView witness(UUID id) {
        TenantContext.Principal p = Workplace.require();
        NursingStore.Locked a = store.lockAdministration(p.organizationId(), p.facilityId(), id)
                .orElseThrow(() -> new NotFoundException("ADMINISTRATION_NOT_FOUND", "No such dose here."));
        care.require(store.patientOf(id));
        if (!"AWAITING_WITNESS".equals(a.view().status()) || a.view().errorMarkedAt() != null) {
            throw new ConflictException("NOT_AWAITING_WITNESS", "This dose is not waiting for a witness.");
        }
        if (a.recordedBy().equals(p.userId())) {
            throw new DomainException("OWN_DOSE", "A second nurse must witness a controlled medicine.",
                    HttpStatus.FORBIDDEN);
        }
        Instant now = clock.instant();
        if (Duration.between(a.view().recordedAt(), now).compareTo(WITNESS_WINDOW) > 0) {
            throw new ConflictException("WITNESS_TOO_LATE",
                    "More than an hour has passed. Report the unwitnessed dose to the nurse in charge.");
        }
        store.witness(id, p.userId(), Workplace.signedInName(), now);
        return store.administration(id).orElseThrow();
    }

    @Transactional
    @Audited(action = "MEDICATION_ENTERED_IN_ERROR", resourceType = "medication_administration")
    public AdministrationView administrationInError(UUID id, String reason) {
        TenantContext.Principal p = Workplace.require();
        NursingStore.Locked a = store.lockAdministration(p.organizationId(), p.facilityId(), id)
                .orElseThrow(() -> new NotFoundException("ADMINISTRATION_NOT_FOUND", "No such dose here."));
        care.require(store.patientOf(id));
        if (a.view().errorMarkedAt() != null) {
            throw new ConflictException("ALREADY_IN_ERROR", "This entry is already marked entered in error.");
        }
        store.administrationInError(id, reason.trim(), p.userId(), Workplace.signedInName(), clock.instant());
        return store.administration(id).orElseThrow();
    }

    /** The nursing station: admitted patients here, the sickest first by their latest score. */
    @Transactional(readOnly = true)
    public List<Inpatient> inpatients() {
        TenantContext.Principal p = Workplace.require();
        return store.inpatients(p.organizationId(), p.facilityId(), clock.instant());
    }

    // ----- helpers

    private AdministrationView replay(TenantContext.Principal p, AdministrationView existing, AdministrationRequest r) {
        UUID owner = store.keyOwner(p.organizationId(), r.idempotencyKey()).orElseThrow();
        if (!owner.equals(p.userId()) || !existing.orderId().equals(r.orderId())
                || !existing.outcome().equals(r.outcome())) {
            throw new ConflictException("IDEMPOTENCY_KEY_REUSED", "That key belongs to a different dose.");
        }
        return existing;
    }

    private MarLine line(TenantContext.Principal p, MedicationOrder o) {
        SafetyVerdict v = safety.check(o.patientId(), p.organizationId(), o.name(), o.drugClass());
        List<AdministrationView> given = store.administrations(o.id());
        Instant last = given.stream().filter(a -> "GIVEN".equals(a.outcome()) && a.errorMarkedAt() == null)
                .map(AdministrationView::administeredAt).max(Instant::compareTo).orElse(null);
        return new MarLine(o.id(), o.code(), o.name(), o.dose(), o.route(), o.frequency(), o.durationDays(),
                o.instructions(), o.priority(), o.orderedByName(), o.orderedAt(), o.controlled(),
                v.code() == null ? null : v.message(), last, given);
    }

    private Stay admitted(TenantContext.Principal p, UUID patientId) {
        return store.liveStay(p.organizationId(), p.facilityId(), patientId)
                .orElseThrow(() -> new ConflictException("NOT_ADMITTED", "This patient is not admitted here."));
    }

    private static void inWindow(Instant at, Instant now, String field) {
        if (at.isAfter(now.plus(FUTURE_SLACK))) {
            throw bad("TIME_IN_FUTURE", "The time is in the future.");
        }
        if (at.isBefore(now.minus(BACK_TIME))) {
            throw bad("TIME_TOO_OLD", "Entries more than twelve hours late need the nurse in charge (" + field + ").");
        }
    }

    private static Map<String, Object> ids(TenantContext.Principal p, UUID patient, UUID admission) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("organizationId", p.organizationId().toString());
        m.put("facilityId", p.facilityId().toString());
        m.put("patientId", patient.toString());
        m.put("admissionId", admission.toString());
        return m;
    }

    private static int length(String s) {
        return s == null ? 0 : s.trim().length();
    }

    private static DomainException bad(String code, String message) {
        return new DomainException(code, message, HttpStatus.BAD_REQUEST);
    }
}
