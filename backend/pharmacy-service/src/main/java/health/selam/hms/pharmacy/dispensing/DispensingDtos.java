package health.selam.hms.pharmacy.dispensing;

import health.selam.hms.pharmacy.PharmacyRules.Allocation;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class DispensingDtos {

    /** A medication order as the clinical service sent it. */
    public record IncomingPrescription(UUID clinicalOrderId, UUID encounterId, UUID organizationId, UUID facilityId,
                                       UUID patientId, String medicineCode, String itemName, String dose,
                                       String route, String frequency, Integer durationDays, BigDecimal quantity,
                                       String instructions, String priority, String safetyOverrideReason,
                                       UUID prescriberId, String prescriberName, Instant prescribedAt) {}

    public record RejectRequest(@NotBlank @Size(max = 500) String reason) {}

    public record DispenseLine(
            @NotNull UUID itemId,
            @NotNull @DecimalMin("0.001") @DecimalMax("9999999") @Digits(integer = 7, fraction = 3) BigDecimal quantity) {}

    public record DispenseRequest(@NotEmpty @Size(max = 50) List<@Valid @NotNull DispenseLine> lines,
                                  boolean counselled) {}

    public record QueueEntry(UUID id, UUID encounterId, UUID patientId, String prescriberName, String status,
                             Instant prescribedAt, String priority, int items, int toVerify, int toDispense,
                             boolean controlled) {}

    /** {@code plan} is the batches the remaining quantity would come from; only pharmacists see it. */
    public record ItemView(UUID id, UUID clinicalOrderId, UUID medicineId, String medicineCode, String medicineName,
                           String dose, String route, String frequency, Integer durationDays, BigDecimal quantity,
                           BigDecimal dispensedQuantity, String unitOfIssue, boolean controlled, String priority,
                           String instructions, String safetyOverrideReason, String status, UUID verifiedBy,
                           String verifiedByName, Instant verifiedAt, String rejectedReason, BigDecimal onHand,
                           List<Allocation> plan, Payment payment) {}

    /**
     * Billing's word that the item's charge is settled, so it may be given out: PAID, DEFERRED (released before
     * payment, with the reason as the note), or BEFORE_GATE (verified before payment was required). Null while
     * the patient has still to pay.
     */
    public record Payment(String basis, String invoiceNumber, String clearedByName, Instant clearedAt, String note) {}

    public record DispensedLine(UUID itemId, String medicineName, String batchNumber, LocalDate expiryDate,
                                BigDecimal quantity) {}

    public record DispensingView(UUID id, String dispensedByName, String checkedByName, boolean counselled,
                                 Instant dispensedAt, List<DispensedLine> lines) {}

    public record PrescriptionView(UUID id, UUID encounterId, UUID patientId, UUID prescriberId, String prescriberName,
                                   String status, Instant prescribedAt, List<ItemView> items,
                                   List<DispensingView> dispensings) {}

    private DispensingDtos() {}
}
