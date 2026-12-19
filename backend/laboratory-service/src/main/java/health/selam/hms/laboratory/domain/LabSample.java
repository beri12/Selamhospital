package health.selam.hms.laboratory.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/**
 * A sample is the physical tube. Its barcode is the only thing that links the
 * bench to the patient, so the barcode is unique across the whole organisation,
 * never only within a facility.
 */
@Entity
@Table(name = "lab_samples")
public class LabSample {

    @Id
    private UUID id;

    @Column(name = "lab_order_id", nullable = false)
    private UUID labOrderId;

    @Column(name = "organization_id", nullable = false)
    private UUID organizationId;

    @Column(name = "barcode", nullable = false, unique = true, length = 100)
    private String barcode;

    @Column(name = "sample_type", nullable = false, length = 60)
    private String sampleType;

    @Column(name = "collected_at")
    private Instant collectedAt;

    @Column(name = "collected_by")
    private UUID collectedBy;

    @Column(name = "received_at")
    private Instant receivedAt;

    @Column(name = "status", nullable = false, length = 30)
    private String status;

    @Column(name = "rejection_reason", length = 255)
    private String rejectionReason;

    protected LabSample() {}

    public LabSample(UUID id, UUID labOrderId, UUID organizationId, String barcode, String sampleType) {
        this.id = id;
        this.labOrderId = labOrderId;
        this.organizationId = organizationId;
        this.barcode = barcode;
        this.sampleType = sampleType;
        this.status = "LABELLED";
    }

    public void collect(UUID collector) {
        this.collectedAt = Instant.now();
        this.collectedBy = collector;
        this.status = "COLLECTED";
    }

    public void receive() {
        if (collectedAt == null) {
            throw new IllegalStateException("A sample cannot be received before it has been collected.");
        }
        this.receivedAt = Instant.now();
        this.status = "RECEIVED";
    }

    public void reject(String reason) {
        this.status = "REJECTED";
        this.rejectionReason = reason;
    }

    /** Turnaround is measured from collection, which is what a clinician actually waits for. */
    public Duration ageSinceCollection() {
        return collectedAt == null ? Duration.ZERO : Duration.between(collectedAt, Instant.now());
    }

    public UUID getId() { return id; }
    public UUID getLabOrderId() { return labOrderId; }
    public String getBarcode() { return barcode; }
    public String getSampleType() { return sampleType; }
    public Instant getCollectedAt() { return collectedAt; }
    public Instant getReceivedAt() { return receivedAt; }
    public String getStatus() { return status; }
    public String getRejectionReason() { return rejectionReason; }
}
