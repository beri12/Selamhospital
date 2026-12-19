package health.selam.hms.clinical.service;

import health.selam.hms.clinical.domain.ClinicalNote;
import health.selam.hms.clinical.domain.ClinicalOrder;
import health.selam.hms.clinical.domain.Diagnosis;
import health.selam.hms.clinical.domain.Encounter;
import health.selam.hms.clinical.domain.OrderType;
import health.selam.hms.clinical.domain.VitalSign;
import health.selam.hms.clinical.dto.ClinicalDtos;
import health.selam.hms.clinical.event.ClinicalEvents;
import health.selam.hms.clinical.repository.ClinicalNoteRepository;
import health.selam.hms.clinical.repository.ClinicalOrderRepository;
import health.selam.hms.clinical.repository.DiagnosisRepository;
import health.selam.hms.clinical.repository.EncounterRepository;
import health.selam.hms.clinical.repository.VitalSignRepository;
import health.selam.hms.common.audit.Audited;
import health.selam.hms.common.error.ConflictException;
import health.selam.hms.common.error.NotFoundException;
import health.selam.hms.common.outbox.OutboxRecorder;
import health.selam.hms.common.tenant.TenantContext;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class EncounterService {

    private static final Logger log = LoggerFactory.getLogger(EncounterService.class);

    private final EncounterRepository encounters;
    private final ClinicalNoteRepository notes;
    private final DiagnosisRepository diagnoses;
    private final VitalSignRepository vitals;
    private final ClinicalOrderRepository orders;
    private final PrescribingSafetyService safety;
    private final OutboxRecorder outbox;

    public EncounterService(EncounterRepository encounters, ClinicalNoteRepository notes,
                            DiagnosisRepository diagnoses, VitalSignRepository vitals,
                            ClinicalOrderRepository orders, PrescribingSafetyService safety,
                            OutboxRecorder outbox) {
        this.encounters = encounters;
        this.notes = notes;
        this.diagnoses = diagnoses;
        this.vitals = vitals;
        this.orders = orders;
        this.safety = safety;
        this.outbox = outbox;
    }

    @Transactional
    @Audited(action = "ENCOUNTER_START", resourceType = "encounter")
    public ClinicalDtos.EncounterResponse start(ClinicalDtos.StartEncounterRequest request) {
        TenantContext.Principal p = TenantContext.require();
        Encounter encounter = Encounter.start(UUID.randomUUID(), p.organizationId(), p.facilityId(),
                request.patientId(), request.appointmentId(), p.userId(),
                request.encounterType(), request.presentingComplaint());
        encounters.save(encounter);
        outbox.record(ClinicalEvents.AGGREGATE, encounter.getId(), "EncounterStarted", 1,
                ClinicalEvents.encounterStarted(encounter));
        return ClinicalDtos.EncounterResponse.from(encounter);
    }

    @Transactional
    public ClinicalDtos.EncounterResponse addNote(UUID encounterId, ClinicalDtos.AddNoteRequest request) {
        TenantContext.Principal p = TenantContext.require();
        Encounter encounter = load(encounterId);
        requireOpen(encounter);
        ClinicalNote note = ClinicalNote.first(UUID.randomUUID(), encounterId, p.organizationId(),
                request.noteType(), request.content(), p.userId(), request.aiAssisted(), request.aiModelVersion());
        notes.save(note);
        if (request.aiAssisted()) {
            log.info("Note {} on encounter {} was drafted with assistance from model {} and accepted by {}",
                    note.getId(), encounterId, request.aiModelVersion(), p.userId());
        }
        return ClinicalDtos.EncounterResponse.from(encounter);
    }

    @Transactional
    public ClinicalDtos.VitalResponse recordVital(UUID encounterId, ClinicalDtos.RecordVitalRequest request) {
        TenantContext.Principal p = TenantContext.require();
        Encounter encounter = load(encounterId);
        requireOpen(encounter);
        VitalSign vital = new VitalSign(UUID.randomUUID(), encounterId, encounter.getPatientId(),
                p.organizationId(), request.measurementType().toUpperCase(), request.value(), request.unit(),
                request.measuredAt() == null ? Instant.now() : request.measuredAt(), p.userId());
        vitals.save(vital);
        if ("HH".equals(vital.getAbnormalFlag()) || "LL".equals(vital.getAbnormalFlag())) {
            outbox.record(ClinicalEvents.AGGREGATE, encounterId, "VitalSignCritical", 1,
                    ClinicalEvents.vitalCritical(encounter, vital));
        }
        return ClinicalDtos.VitalResponse.from(vital);
    }

    @Transactional
    public void addDiagnosis(UUID encounterId, ClinicalDtos.AddDiagnosisRequest request) {
        TenantContext.Principal p = TenantContext.require();
        Encounter encounter = load(encounterId);
        requireOpen(encounter);
        Diagnosis diagnosis = new Diagnosis(UUID.randomUUID(), encounterId, p.organizationId(),
                request.codingSystem(), request.code(), request.name(), request.rank(), p.userId());
        diagnoses.save(diagnosis);
        outbox.record(ClinicalEvents.AGGREGATE, encounterId, "DiagnosisRecorded", 1,
                ClinicalEvents.diagnosisRecorded(encounter, diagnosis));
    }

    /**
     * Placing an order. A medication order passes through the safety check
     * first. A blocked order can only proceed with a written override, which is
     * stored on the order and sent to the audit trail.
     */
    @Transactional
    @Audited(action = "ORDER_PLACE", resourceType = "encounter")
    public ClinicalDtos.OrderResponse placeOrder(UUID encounterId, ClinicalDtos.PlaceOrderRequest request) {
        TenantContext.Principal p = TenantContext.require();
        Encounter encounter = load(encounterId);
        requireOpen(encounter);

        String warning = null;
        if (request.orderType() == OrderType.MEDICATION) {
            PrescribingSafetyService.SafetyVerdict verdict =
                    safety.check(encounter.getPatientId(), p.organizationId(), request.itemName());
            if (verdict.blocked() && isBlank(request.safetyOverrideReason())) {
                throw new ConflictException("PRESCRIBING_BLOCKED", verdict.message()
                        + " Choose an alternative, or override with a written reason.");
            }
            warning = verdict.message();
        }

        ClinicalOrder order = ClinicalOrder.place(UUID.randomUUID(), encounterId, encounter.getPatientId(),
                p.organizationId(), encounter.getFacilityId(), request.orderType(), request.itemCode(),
                request.itemName(), request.instructions(), request.priority(), p.userId());
        if (!isBlank(request.safetyOverrideReason())) {
            order.recordSafetyOverride(request.safetyOverrideReason());
            log.warn("Safety override on order {} for patient {} by {}: {}",
                    order.getId(), encounter.getPatientId(), p.userId(), request.safetyOverrideReason());
        }
        orders.save(order);
        outbox.record(ClinicalEvents.AGGREGATE, order.getId(), "OrderPlaced", 1,
                ClinicalEvents.orderPlaced(encounter, order));
        return ClinicalDtos.OrderResponse.from(order, warning);
    }

    /**
     * Signing. An encounter with no diagnosis is not signable, because a bill
     * and an insurance claim both need one.
     */
    @Transactional
    @Audited(action = "ENCOUNTER_SIGN", resourceType = "encounter")
    public ClinicalDtos.EncounterResponse sign(UUID encounterId) {
        TenantContext.Principal p = TenantContext.require();
        Encounter encounter = load(encounterId);
        if (encounter.isSigned()) {
            throw new ConflictException("ALREADY_SIGNED", "This encounter has already been signed.");
        }
        if (diagnoses.findByEncounterId(encounterId).isEmpty()) {
            throw new ConflictException("DIAGNOSIS_REQUIRED",
                    "Record at least one diagnosis before signing the encounter.");
        }
        encounter.sign(p.userId());
        outbox.record(ClinicalEvents.AGGREGATE, encounterId, "EncounterSigned", 1,
                ClinicalEvents.encounterSigned(encounter));
        return ClinicalDtos.EncounterResponse.from(encounter);
    }

    @Transactional(readOnly = true)
    @Audited(action = "ENCOUNTER_READ", resourceType = "encounter")
    public ClinicalDtos.EncounterResponse findById(UUID encounterId) {
        return ClinicalDtos.EncounterResponse.from(load(encounterId));
    }

    @Transactional(readOnly = true)
    public List<ClinicalDtos.OrderResponse> ordersFor(UUID encounterId) {
        load(encounterId);
        return orders.findByEncounterIdOrderByOrderedAtAsc(encounterId).stream()
                .map(o -> ClinicalDtos.OrderResponse.from(o, null))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<ClinicalDtos.VitalResponse> vitalsFor(UUID encounterId) {
        load(encounterId);
        return vitals.findByEncounterIdOrderByMeasuredAtDesc(encounterId).stream()
                .map(ClinicalDtos.VitalResponse::from)
                .toList();
    }

    private Encounter load(UUID encounterId) {
        return encounters.findByIdAndOrganizationId(encounterId, TenantContext.organizationId())
                .orElseThrow(() -> new NotFoundException("ENCOUNTER_NOT_FOUND", "No encounter with that identifier."));
    }

    private void requireOpen(Encounter encounter) {
        if (encounter.isSigned()) {
            throw new ConflictException("ENCOUNTER_SIGNED",
                    "This encounter is signed. Add an addendum instead of editing it.");
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
