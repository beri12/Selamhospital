package health.selam.hms.clinical.dto;

import health.selam.hms.clinical.domain.ClinicalOrder;
import health.selam.hms.clinical.domain.Encounter;
import health.selam.hms.clinical.domain.EncounterStatus;
import health.selam.hms.clinical.domain.EncounterType;
import health.selam.hms.clinical.domain.NoteType;
import health.selam.hms.clinical.domain.OrderPriority;
import health.selam.hms.clinical.domain.OrderType;
import health.selam.hms.clinical.domain.VitalSign;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Request and response shapes for the clinical API, kept in one place. */
public final class ClinicalDtos {

    public record StartEncounterRequest(
            @NotNull UUID patientId,
            UUID appointmentId,
            @NotNull EncounterType encounterType,
            @Size(max = 500) String presentingComplaint) {}

    public record EncounterResponse(
            UUID id, UUID patientId, UUID clinicianId, EncounterType encounterType,
            EncounterStatus status, String presentingComplaint,
            Instant startedAt, Instant signedAt) {

        public static EncounterResponse from(Encounter e) {
            return new EncounterResponse(e.getId(), e.getPatientId(), e.getClinicianId(), e.getEncounterType(),
                    e.getStatus(), e.getPresentingComplaint(), e.getStartedAt(), e.getSignedAt());
        }
    }

    public record AddNoteRequest(
            @NotNull NoteType noteType,
            @NotBlank String content,
            boolean aiAssisted,
            String aiModelVersion) {}

    public record RecordVitalRequest(
            @NotBlank String measurementType,
            @NotNull BigDecimal value,
            @NotBlank String unit,
            Instant measuredAt) {}

    public record VitalResponse(String measurementType, BigDecimal value, String unit,
                                String abnormalFlag, Instant measuredAt) {

        public static VitalResponse from(VitalSign v) {
            return new VitalResponse(v.getMeasurementType(), v.getValue(), v.getUnit(),
                    v.getAbnormalFlag(), v.getMeasuredAt());
        }
    }

    public record AddDiagnosisRequest(
            @NotBlank String codingSystem,
            @NotBlank String code,
            @NotBlank String name,
            @NotBlank String rank) {}

    public record PlaceOrderRequest(
            @NotNull OrderType orderType,
            @NotBlank String itemCode,
            @NotBlank String itemName,
            String instructions,
            @NotNull OrderPriority priority,
            String safetyOverrideReason) {}

    public record OrderResponse(UUID id, OrderType orderType, String itemCode, String itemName,
                                OrderPriority priority, String status, Instant orderedAt, String warning) {

        public static OrderResponse from(ClinicalOrder o, String warning) {
            return new OrderResponse(o.getId(), o.getOrderType(), o.getItemCode(), o.getItemName(),
                    o.getPriority(), o.getStatus().name(), o.getOrderedAt(), warning);
        }
    }

    public record SignEncounterRequest(@NotNull Boolean confirmed) {}

    private ClinicalDtos() {}
}
