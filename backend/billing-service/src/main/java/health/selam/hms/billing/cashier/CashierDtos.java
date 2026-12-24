package health.selam.hms.billing.cashier;

import health.selam.hms.billing.invoices.InvoiceDtos.LineView;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class CashierDtos {

    private CashierDtos() {}

    public record OpenShiftRequest(
            @NotBlank @Size(max = 60) String counterName,
            @NotNull @DecimalMin("0") @DecimalMax("100000000") @Digits(integer = 9, fraction = 2)
            BigDecimal openingFloat) {}

    public record CloseShiftRequest(
            @NotNull @DecimalMin("0") @DecimalMax("100000000") @Digits(integer = 9, fraction = 2)
            BigDecimal countedCash,
            @Size(max = 500) String note) {}

    /**
     * A payment against an issued invoice. The idempotency key is made by the
     * counter once per attempt: sent again, it returns the first result instead
     * of taking the money twice.
     */
    public record PaymentRequest(
            @NotNull @Pattern(regexp = "CASH|BANK_TRANSFER|TELEBIRR") String method,
            @NotNull @DecimalMin("0.01") @DecimalMax("100000000") @Digits(integer = 9, fraction = 2) BigDecimal amount,
            @DecimalMin("0.01") @DecimalMax("100000000") @Digits(integer = 9, fraction = 2) BigDecimal tendered,
            @Size(max = 150) String reference,
            @NotBlank @Size(min = 8, max = 120) String idempotencyKey) {}

    public record MethodTotal(String method, int payments, BigDecimal amount) {}

    public record ShiftView(UUID id, String counterName, UUID openedBy, String openedByName, Instant openedAt,
                            BigDecimal openingFloat, String status, List<MethodTotal> totals, BigDecimal cashTaken,
                            BigDecimal expectedCash, BigDecimal countedCash, BigDecimal variance, String varianceNote,
                            String closedByName, Instant closedAt) {}

    public record ShiftPayment(UUID id, String receiptNumber, UUID invoiceId, String invoiceNumber, UUID patientId,
                               String method, BigDecimal amount, String currency, String reference, Instant paidAt) {}

    public record ShiftReport(ShiftView shift, String currency, List<ShiftPayment> payments) {}

    public record ReceiptView(UUID paymentId, String receiptNumber, String facilityName, String facilityCode,
                              UUID invoiceId, String invoiceNumber, UUID patientId, String method, BigDecimal amount,
                              String currency, BigDecimal tendered, BigDecimal changeGiven, String reference,
                              String takenByName, String counterName, Instant paidAt, BigDecimal invoiceTotal,
                              BigDecimal paidToDate, BigDecimal outstandingAfter, List<LineView> lines) {}
}
