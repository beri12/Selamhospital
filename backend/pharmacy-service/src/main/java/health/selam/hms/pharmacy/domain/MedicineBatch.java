package health.selam.hms.pharmacy.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * A batch of one medicine. Dispensing is always from a batch, never from a
 * medicine, because expiry and recall both work at batch level.
 */
@Entity
@Table(name = "medicine_batches")
public class MedicineBatch {

    @Id
    private UUID id;

    @Column(name = "medicine_id", nullable = false)
    private UUID medicineId;

    @Column(name = "organization_id", nullable = false)
    private UUID organizationId;

    @Column(name = "batch_number", nullable = false, length = 100)
    private String batchNumber;

    @Column(name = "expiry_date", nullable = false)
    private LocalDate expiryDate;

    @Column(name = "purchase_price", precision = 19, scale = 4)
    private BigDecimal purchasePrice;

    @Column(name = "selling_price", nullable = false, precision = 19, scale = 4)
    private BigDecimal sellingPrice;

    @Column(name = "status", nullable = false, length = 30)
    private String status;

    protected MedicineBatch() {}

    public MedicineBatch(UUID id, UUID medicineId, UUID organizationId, String batchNumber,
                         LocalDate expiryDate, BigDecimal purchasePrice, BigDecimal sellingPrice) {
        this.id = id;
        this.medicineId = medicineId;
        this.organizationId = organizationId;
        this.batchNumber = batchNumber;
        this.expiryDate = expiryDate;
        this.purchasePrice = purchasePrice;
        this.sellingPrice = sellingPrice;
        this.status = "ACTIVE";
    }

    public boolean isExpired(LocalDate on) {
        return !expiryDate.isAfter(on);
    }

    public boolean isDispensable(LocalDate on) {
        return "ACTIVE".equals(status) && !isExpired(on);
    }

    public void recall(String reason) {
        this.status = "RECALLED";
    }

    public UUID getId() { return id; }
    public UUID getMedicineId() { return medicineId; }
    public String getBatchNumber() { return batchNumber; }
    public LocalDate getExpiryDate() { return expiryDate; }
    public BigDecimal getSellingPrice() { return sellingPrice; }
    public String getStatus() { return status; }
}
