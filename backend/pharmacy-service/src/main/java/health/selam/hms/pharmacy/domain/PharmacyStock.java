package health.selam.hms.pharmacy.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.util.UUID;

/**
 * Stock of one batch at one dispensing point. Reservation and release are
 * separate from the physical deduction, so a prescription being prepared cannot
 * be dispensed twice from two counters.
 */
@Entity
@Table(name = "pharmacy_stocks")
public class PharmacyStock {

    @Id
    private UUID id;

    @Column(name = "facility_id", nullable = false)
    private UUID facilityId;

    @Column(name = "warehouse_id", nullable = false)
    private UUID warehouseId;

    @Column(name = "medicine_batch_id", nullable = false)
    private UUID medicineBatchId;

    @Column(name = "quantity_available", nullable = false, precision = 14, scale = 3)
    private BigDecimal quantityAvailable;

    @Column(name = "quantity_reserved", nullable = false, precision = 14, scale = 3)
    private BigDecimal quantityReserved;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    protected PharmacyStock() {}

    public PharmacyStock(UUID id, UUID facilityId, UUID warehouseId, UUID medicineBatchId, BigDecimal quantity) {
        this.id = id;
        this.facilityId = facilityId;
        this.warehouseId = warehouseId;
        this.medicineBatchId = medicineBatchId;
        this.quantityAvailable = quantity;
        this.quantityReserved = BigDecimal.ZERO;
    }

    public BigDecimal freeQuantity() {
        return quantityAvailable.subtract(quantityReserved);
    }

    public void reserve(BigDecimal quantity) {
        if (freeQuantity().compareTo(quantity) < 0) {
            throw new IllegalStateException("Only " + freeQuantity() + " units are free in this batch.");
        }
        this.quantityReserved = this.quantityReserved.add(quantity);
    }

    public void releaseReservation(BigDecimal quantity) {
        this.quantityReserved = this.quantityReserved.subtract(quantity).max(BigDecimal.ZERO);
    }

    public void dispense(BigDecimal quantity) {
        if (quantityAvailable.compareTo(quantity) < 0) {
            throw new IllegalStateException("Not enough stock to dispense.");
        }
        this.quantityAvailable = this.quantityAvailable.subtract(quantity);
        this.quantityReserved = this.quantityReserved.subtract(quantity).max(BigDecimal.ZERO);
    }

    public void receive(BigDecimal quantity) {
        this.quantityAvailable = this.quantityAvailable.add(quantity);
    }

    public UUID getId() { return id; }
    public UUID getFacilityId() { return facilityId; }
    public UUID getWarehouseId() { return warehouseId; }
    public UUID getMedicineBatchId() { return medicineBatchId; }
    public BigDecimal getQuantityAvailable() { return quantityAvailable; }
    public BigDecimal getQuantityReserved() { return quantityReserved; }
}
