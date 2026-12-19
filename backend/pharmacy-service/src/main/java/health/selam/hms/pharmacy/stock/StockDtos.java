package health.selam.hms.pharmacy.stock;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

public final class StockDtos {

    /** Stock arriving at this facility's pharmacy. {@code unitCost} is what it cost, for valuation; optional. */
    public record ReceiptRequest(
            @NotNull UUID medicineId,
            @NotBlank @Size(max = 100) String batchNumber,
            @NotNull LocalDate expiryDate,
            @NotNull @DecimalMin(value = "0.001") @DecimalMax("9999999") @Digits(integer = 7, fraction = 3) BigDecimal quantity,
            @DecimalMin("0") @Digits(integer = 15, fraction = 4) BigDecimal unitCost) {}

    /** A count correction: positive adds, negative removes. */
    public record AdjustmentRequest(
            @NotNull @DecimalMin("-9999999") @DecimalMax("9999999") @Digits(integer = 7, fraction = 3) BigDecimal change,
            @NotBlank @Size(max = 255) String reason) {}

    public record RecallRequest(@NotBlank @Size(max = 255) String reason) {}

    public record StockLine(UUID stockId, UUID medicineId, String medicineCode, String medicineName, String unitOfIssue,
                            boolean controlled, UUID batchId, String batchNumber, LocalDate expiryDate,
                            String batchStatus, BigDecimal available, boolean expired, boolean expiringSoon) {}

    public record Movement(UUID id, String movementType, BigDecimal quantity, String reason, String performedByName,
                           java.time.Instant at) {}

    private StockDtos() {}
}
