package health.selam.hms.billing.domain;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * A patient invoice. Money is always NUMERIC(19,4) and never a double, and the
 * totals are recomputed from the lines rather than trusted from a client.
 */
@Entity
@Table(name = "invoices")
public class Invoice {

    @Id
    private UUID id;

    @Column(name = "organization_id", nullable = false)
    private UUID organizationId;

    @Column(name = "facility_id", nullable = false)
    private UUID facilityId;

    @Column(name = "patient_id", nullable = false)
    private UUID patientId;

    @Column(name = "encounter_id")
    private UUID encounterId;

    @Column(name = "invoice_number", nullable = false, length = 60)
    private String invoiceNumber;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "currency", nullable = false, length = 3, columnDefinition = "char(3)")
    private String currency;

    @Column(name = "subtotal", nullable = false, precision = 19, scale = 4)
    private BigDecimal subtotal;

    @Column(name = "covered_total", nullable = false, precision = 19, scale = 4)
    private BigDecimal coveredTotal;

    @Column(name = "tax_total", nullable = false, precision = 19, scale = 4)
    private BigDecimal taxTotal;

    @Column(name = "discount_total", nullable = false, precision = 19, scale = 4)
    private BigDecimal discountTotal;

    @Column(name = "patient_total", nullable = false, precision = 19, scale = 4)
    private BigDecimal patientTotal;

    @Column(name = "paid_total", nullable = false, precision = 19, scale = 4)
    private BigDecimal paidTotal;

    @Column(name = "status", nullable = false, length = 30)
    private String status;

    @Column(name = "issued_at")
    private Instant issuedAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    @OneToMany(mappedBy = "invoice", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<InvoiceLine> lines = new ArrayList<>();

    protected Invoice() {}

    public static Invoice open(UUID id, UUID organizationId, UUID facilityId, UUID patientId,
                               UUID encounterId, String invoiceNumber, String currency) {
        Invoice i = new Invoice();
        i.id = id;
        i.organizationId = organizationId;
        i.facilityId = facilityId;
        i.patientId = patientId;
        i.encounterId = encounterId;
        i.invoiceNumber = invoiceNumber;
        i.currency = currency;
        i.subtotal = BigDecimal.ZERO;
        i.coveredTotal = BigDecimal.ZERO;
        i.taxTotal = BigDecimal.ZERO;
        i.discountTotal = BigDecimal.ZERO;
        i.patientTotal = BigDecimal.ZERO;
        i.paidTotal = BigDecimal.ZERO;
        i.status = "OPEN";
        i.createdAt = Instant.now();
        return i;
    }

    public void addLine(InvoiceLine line) {
        requireOpen();
        line.attachTo(this);
        lines.add(line);
        recalculate();
    }

    public void removeLine(UUID lineId) {
        requireOpen();
        lines.removeIf(l -> l.getId().equals(lineId));
        recalculate();
    }

    private void recalculate() {
        this.subtotal = sum(InvoiceLine::getLineTotal);
        this.coveredTotal = sum(InvoiceLine::getCoveredAmount);
        this.taxTotal = sum(InvoiceLine::getTaxAmount);
        this.discountTotal = sum(InvoiceLine::getDiscountAmount);
        this.patientTotal = subtotal
                .subtract(coveredTotal)
                .subtract(discountTotal)
                .add(taxTotal)
                .setScale(4, RoundingMode.HALF_UP)
                .max(BigDecimal.ZERO);
    }

    private BigDecimal sum(java.util.function.Function<InvoiceLine, BigDecimal> field) {
        return lines.stream().map(field).reduce(BigDecimal.ZERO, BigDecimal::add)
                .setScale(4, RoundingMode.HALF_UP);
    }

    public void issue() {
        requireOpen();
        if (lines.isEmpty()) {
            throw new IllegalStateException("An invoice with no lines cannot be issued.");
        }
        this.status = "ISSUED";
        this.issuedAt = Instant.now();
    }

    public void applyPayment(BigDecimal amount) {
        if (!"ISSUED".equals(status) && !"PART_PAID".equals(status)) {
            throw new IllegalStateException("Only an issued invoice can take a payment.");
        }
        this.paidTotal = this.paidTotal.add(amount);
        if (this.paidTotal.compareTo(this.patientTotal) >= 0) {
            this.status = "PAID";
        } else {
            this.status = "PART_PAID";
        }
    }

    public BigDecimal outstanding() {
        return patientTotal.subtract(paidTotal).max(BigDecimal.ZERO);
    }

    private void requireOpen() {
        if (!"OPEN".equals(status)) {
            throw new IllegalStateException("This invoice is " + status.toLowerCase() + " and cannot be changed.");
        }
    }

    public UUID getId() { return id; }
    public UUID getPatientId() { return patientId; }
    public UUID getEncounterId() { return encounterId; }
    public UUID getFacilityId() { return facilityId; }
    public UUID getOrganizationId() { return organizationId; }
    public String getInvoiceNumber() { return invoiceNumber; }
    public String getCurrency() { return currency; }
    public BigDecimal getSubtotal() { return subtotal; }
    public BigDecimal getCoveredTotal() { return coveredTotal; }
    public BigDecimal getPatientTotal() { return patientTotal; }
    public BigDecimal getPaidTotal() { return paidTotal; }
    public String getStatus() { return status; }
    public List<InvoiceLine> getLines() { return lines; }
}
