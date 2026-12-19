package health.selam.hms.clinical.triage;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class TriageDtos {

    private TriageDtos() {}

    /** Every measurement is optional: a patient in danger is treated first and measured after. */
    public record Vitals(
            @Digits(integer = 3, fraction = 1) BigDecimal temperature,
            @Digits(integer = 3, fraction = 0) BigDecimal pulse,
            @Digits(integer = 3, fraction = 0) BigDecimal respiration,
            @Digits(integer = 3, fraction = 0) BigDecimal systolic,
            @Digits(integer = 3, fraction = 0) BigDecimal diastolic,
            @Digits(integer = 3, fraction = 0) BigDecimal oxygenSaturation,
            @Digits(integer = 3, fraction = 2) BigDecimal weight,
            @Digits(integer = 3, fraction = 1) BigDecimal height) {}

    public record RecordTriageRequest(
            @NotNull UUID patientId,
            UUID ticketId,
            UUID appointmentId,
            @NotBlank @Size(max = 500) String chiefComplaint,
            @NotNull @Pattern(regexp = "RED|ORANGE|YELLOW|GREEN|BLUE") String level,
            @Min(0) @Max(10) Integer painScore,
            @Size(max = 2000) String notes,
            @Valid Vitals vitals) {}

    /**
     * One measurement. {@code flag} is L, H, LL or HH against adult reference
     * bands, or null when normal or when the bands were not applied.
     */
    public record VitalView(VitalKind kind, BigDecimal value, String unit, String flag) {}

    public record TriageView(UUID id, UUID patientId, UUID ticketId, UUID appointmentId, String chiefComplaint,
                             String level, Integer painScore, String notes, boolean adultBands, UUID assessedBy,
                             String assessedByName, Instant assessedAt, List<VitalView> vitals) {}
}
