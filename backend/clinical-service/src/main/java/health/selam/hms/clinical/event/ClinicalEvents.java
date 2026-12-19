package health.selam.hms.clinical.event;

import health.selam.hms.clinical.domain.ClinicalOrder;
import health.selam.hms.clinical.domain.Diagnosis;
import health.selam.hms.clinical.domain.Encounter;
import health.selam.hms.clinical.domain.VitalSign;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * Events published by the clinical service. The laboratory, pharmacy, billing
 * and analytics services all react to these, and none of them reads a clinical
 * table directly.
 */
public final class ClinicalEvents {

    public static final String AGGREGATE = "clinical";

    public static Map<String, Object> encounterStarted(Encounter e) {
        return envelope("EncounterStarted", e, Map.of(
                "encounterId", e.getId(),
                "patientId", e.getPatientId(),
                "encounterType", e.getEncounterType().name(),
                "clinicianId", e.getClinicianId()));
    }

    public static Map<String, Object> encounterSigned(Encounter e) {
        return envelope("EncounterSigned", e, Map.of(
                "encounterId", e.getId(),
                "patientId", e.getPatientId(),
                "signedBy", e.getSignedBy(),
                "signedAt", e.getSignedAt().toString()));
    }

    public static Map<String, Object> diagnosisRecorded(Encounter e, Diagnosis d) {
        return envelope("DiagnosisRecorded", e, Map.of(
                "encounterId", e.getId(),
                "patientId", e.getPatientId(),
                "codingSystem", d.getCodingSystem(),
                "code", d.getCode(),
                "rank", d.getRank()));
    }

    public static Map<String, Object> orderPlaced(Encounter e, ClinicalOrder o) {
        return envelope("OrderPlaced", e, Map.of(
                "orderId", o.getId(),
                "encounterId", e.getId(),
                "patientId", e.getPatientId(),
                "orderType", o.getOrderType().name(),
                "itemCode", o.getItemCode(),
                "itemName", o.getItemName(),
                "priority", o.getPriority().name()));
    }

    public static Map<String, Object> vitalCritical(Encounter e, VitalSign v) {
        return envelope("VitalSignCritical", e, Map.of(
                "encounterId", e.getId(),
                "patientId", e.getPatientId(),
                "measurementType", v.getMeasurementType(),
                "abnormalFlag", v.getAbnormalFlag()));
    }

    private static Map<String, Object> envelope(String eventType, Encounter e, Map<String, Object> payload) {
        return Map.of(
                "eventId", UUID.randomUUID().toString(),
                "eventType", eventType,
                "eventVersion", 1,
                "organizationId", e.getOrganizationId().toString(),
                "facilityId", e.getFacilityId().toString(),
                "aggregateId", e.getId().toString(),
                "occurredAt", Instant.now().toString(),
                "payload", payload);
    }

    private ClinicalEvents() {}
}
