package health.selam.hms.billing.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.UUID;

@Entity
@Table(name = "invoice_lines")
public class InvoiceLine {

    @Id
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "invoice_id", nullable = false)
    private Invoice invoice;

    @Column(name = "service_code", nullable = false, length = 80)
    private String serviceCode;

    @Column(name = "description", nullable = false, length = 255)
    private String description;

    @Column(name = "source_type", length = 40)
    private String sourceType;

    @Column(name = "source_id")
    private UUID sourceId;

    @Column(name = "quantity", nullable = false, precision = 14, scale = 3)
    private BigDecimal quantity;

    @Column(name = "unit_price", nullable = false, precision = 19, scale = 4)
    private BigDecimal unitPrice;

    @Column(name = "line_total", nullable = false, precision = 19, scale = 4)
    private BigDecimal lineTotal;

    @Column(name = "covered_amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal coveredAmount;

    @Column(name = "discount_amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal discountAmount;

    @Column(name = "tax_amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal taxAmount;

    protected InvoiceLine() {}

    public InvoiceLine(UUID id, String serviceCode, String description, String sourceType, UUID sourceId,
                       BigDecimal quantity, BigDecimal unitPrice, BigDecimal coveragePercent, BigDecimal taxPercent) {
        this.id = id;
        this.serviceCode = serviceCode;
        this.description = description;
        this.sourceType = sourceType;
        this.sourceId = sourceId;
        this.quantity = quantity;
        this.unitPrice = unitPrice;
        this.lineTotal = quantity.multiply(unitPrice).setScale(4, RoundingMode.HALF_UP);
        this.coveredAmount = coveragePercent == null ? BigDecimal.ZERO
                : lineTotal.multiply(coveragePercent).divide(BigDecimal.valueOf(100), 4, RoundingMode.HALF_UP);
        this.discountAmount = BigDecimal.ZERO;
        this.taxAmount = taxPercent == null ? BigDecimal.ZERO
                : lineTotal.subtract(coveredAmount).multiply(taxPercent)
                    .divide(BigDecimal.valueOf(100), 4, RoundingMode.HALF_UP);
    }

    void attachTo(Invoice invoice) {
        this.invoice = invoice;
    }

    public UUID getId() { return id; }
    public String getServiceCode() { return serviceCode; }
    public String getDescription() { return description; }
    public String getSourceType() { return sourceType; }
    public UUID getSourceId() { return sourceId; }
    public BigDecimal getQuantity() { return quantity; }
    public BigDecimal getUnitPrice() { return unitPrice; }
    public BigDecimal getLineTotal() { return lineTotal; }
    public BigDecimal getCoveredAmount() { return coveredAmount; }
    public BigDecimal getDiscountAmount() { return discountAmount; }
    public BigDecimal getTaxAmount() { return taxAmount; }
}
