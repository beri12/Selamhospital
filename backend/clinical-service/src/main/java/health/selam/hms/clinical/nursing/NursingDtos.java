package health.selam.hms.clinical.nursing;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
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

public final class NursingDtos {

    /** Values outside these limits are not physiological; they are typing errors. */
    public record ObservationRequest(@NotNull Instant observedAt,
                                     @Min(1) @Max(80) Integer respiratoryRate,
                                     @Min(50) @Max(100) Integer oxygenSaturation,
                                     Boolean onOxygen,
                                     @Min(40) @Max(300) Integer systolicBp,
                                     @Min(20) @Max(200) Integer diastolicBp,
                                     @Min(20) @Max(250) Integer heartRate,
                                     @Pattern(regexp = "ALERT|CONFUSION|VOICE|PAIN|UNRESPONSIVE") String consciousness,
                                     @DecimalMin("25.0") @DecimalMax("45.0") BigDecimal temperature,
                                     @Min(0) @Max(10) Integer painScore,
                                     @Size(max = 1000) String note) {}

    public record ObservationView(UUID id, UUID patientId, UUID admissionId, Instant observedAt,
                                  Integer respiratoryRate, Integer oxygenSaturation, Boolean onOxygen,
                                  Integer systolicBp, Integer diastolicBp, Integer heartRate, String consciousness,
                                  BigDecimal temperature, Integer painScore, String note, Integer score, String risk,
                                  String recordedByName, Instant recordedAt, String errorReason,
                                  String errorMarkedByName, Instant errorMarkedAt) {}

    public record ErrorRequest(@NotBlank @Size(min = 10, max = 500) String reason) {}

    public record AdministrationRequest(@NotNull UUID orderId,
                                        @NotBlank @Size(min = 8, max = 80) String idempotencyKey,
                                        @NotBlank @Pattern(regexp = "GIVEN|NOT_GIVEN") String outcome,
                                        @NotNull Instant administeredAt,
                                        @Size(max = 120) String doseGiven,
                                        @Size(max = 40) String route,
                                        @Pattern(regexp = "REFUSED|NIL_BY_MOUTH|UNAVAILABLE|HELD|PATIENT_AWAY|OTHER")
                                        String notGivenReason,
                                        @Size(max = 1000) String note,
                                        @Size(max = 500) String allergyOverride,
                                        @Size(max = 500) String repeatReason) {}

    public record AdministrationView(UUID id, UUID orderId, String outcome, String status, String doseGiven,
                                     String route, Instant administeredAt, String notGivenReason, String note,
                                     String allergyOverride, String repeatReason, boolean controlled,
                                     String recordedByName, Instant recordedAt, String witnessedByName,
                                     Instant witnessedAt, String errorReason, String errorMarkedByName,
                                     Instant errorMarkedAt) {}

    /** One line of the medication administration record: the order and what was given against it. */
    public record MarLine(UUID orderId, String medicineCode, String medicineName, String dose, String route,
                          String frequency, Integer durationDays, String instructions, String priority,
                          String orderedByName, Instant orderedAt, boolean controlled, String allergyWarning,
                          Instant lastGivenAt, List<AdministrationView> administrations) {}

    /** The nursing station: each admitted patient and their latest early warning score. */
    public record Inpatient(UUID patientId, UUID admissionId, Instant since, Integer latestScore, String latestRisk,
                            Instant latestObservedAt, int activeMedicines) {}

    private NursingDtos() {}
}
