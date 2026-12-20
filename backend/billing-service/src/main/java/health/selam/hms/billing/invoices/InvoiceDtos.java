package health.selam.hms.billing.invoices;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class InvoiceDtos {

    private InvoiceDtos() {}

    /** A charge to bill: from a completed order or dispensing, or added at the counter. */
    public record Charge(String sourceType, UUID sourceId, UUID organizationId, UUID facilityId, UUID patientId,
                         UUID encounterId, String serviceCode, String description, BigDecimal quantity,
                         LocalDate serviceDate, UUID addedBy, String addedByName, Instant addedAt) {}

    /** An invoice for a patient: the visit's, or a walk-in one when no visit is named. */
    public record OpenInvoiceRequest(@NotNull UUID patientId, UUID encounterId) {}

    public record AddChargeRequest(
            @NotBlank @Size(max = 60) String serviceCode,
            @NotNull @DecimalMin(value = "0.001") @DecimalMax("100000") @Digits(integer = 7, fraction = 3)
            BigDecimal quantity) {}

    public record LineView(UUID id, String serviceCode, String description, String sourceType, UUID sourceId,
                           BigDecimal quantity, BigDecimal unitPrice, BigDecimal lineTotal, String currency,
                           String status, LocalDate serviceDate, String addedByName, Instant addedAt) {}

    public record PaymentSummary(UUID id, String receiptNumber, String method, BigDecimal amount, String currency,
                                 String providerReference, String takenByName, Instant paidAt) {}

    public record InvoiceView(UUID id, String invoiceNumber, UUID patientId, UUID encounterId, String status,
                              String currency, BigDecimal total, BigDecimal paid, BigDecimal outstanding,
                              int unpricedLines, Instant createdAt, Instant issuedAt, String issuedByName,
                              List<LineView> lines, List<PaymentSummary> payments, List<DeferralView> deferrals) {}

    /** Releases the invoice's medicines before payment. What is owed does not change. */
    public record DeferRequest(@NotBlank @Size(min = 5, max = 500) String reason) {}

    public record DeferralView(UUID id, String reason, int charges, String deferredByName, Instant deferredAt) {}

    public record InvoiceSummary(UUID id, String invoiceNumber, UUID patientId, UUID encounterId, String status,
                                 String currency, BigDecimal total, BigDecimal paid, BigDecimal outstanding,
                                 int lines, int unpricedLines, Instant createdAt, Instant issuedAt) {}

    /** A service with a cash price in force today, for adding at the counter. */
    public record PricedService(String serviceCode, String serviceName, BigDecimal unitPrice, String currency,
                                String priceLevel) {}
}
