package health.selam.hms.laboratory.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * One analyte result. A panic value cannot be released until the clinician has
 * been told and the call has been recorded, which the service enforces.
 */
@Entity
@Table(name = "lab_results")
public class LabResult {

    @Id
    private UUID id;

    @Column(name = "lab_order_id", nullable = false)
    private UUID labOrderId;

    @Column(name = "organization_id", nullable = false)
    private UUID organizationId;

    @Column(name = "analyte_code", nullable = false, length = 60)
    private String analyteCode;

    @Column(name = "analyte_name", nullable = false, length = 160)
    private String analyteName;

    @Column(name = "numeric_value", precision = 14, scale = 4)
    private BigDecimal numericValue;

    @Column(name = "text_value", length = 500)
    private String textValue;

    @Column(name = "unit", length = 40)
    private String unit;

    @Column(name = "reference_low", precision = 14, scale = 4)
    private BigDecimal referenceLow;

    @Column(name = "reference_high", precision = 14, scale = 4)
    private BigDecimal referenceHigh;

    @Column(name = "abnormal_flag", length = 20)
    private String abnormalFlag;

    @Column(name = "status", nullable = false, length = 30)
    private String status;

    @Column(name = "entered_by")
    private UUID enteredBy;

    @Column(name = "entered_at")
    private Instant enteredAt;

    @Column(name = "verified_by")
    private UUID verifiedBy;

    @Column(name = "verified_at")
    private Instant verifiedAt;

    @Column(name = "critical_called_at")
    private Instant criticalCalledAt;

    @Column(name = "critical_called_to", length = 160)
    private String criticalCalledTo;

    @Column(name = "source", nullable = false, length = 30)
    private String source;

    protected LabResult() {}

    public LabResult(UUID id, UUID labOrderId, UUID organizationId, String analyteCode, String analyteName,
                     BigDecimal numericValue, String textValue, String unit,
                     BigDecimal referenceLow, BigDecimal referenceHigh, UUID enteredBy, String source) {
        this.id = id;
        this.labOrderId = labOrderId;
        this.organizationId = organizationId;
        this.analyteCode = analyteCode;
        this.analyteName = analyteName;
        this.numericValue = numericValue;
        this.textValue = textValue;
        this.unit = unit;
        this.referenceLow = referenceLow;
        this.referenceHigh = referenceHigh;
        this.enteredBy = enteredBy;
        this.enteredAt = Instant.now();
        this.source = source;
        this.status = "ENTERED";
        this.abnormalFlag = ReferenceRanges.flag(analyteCode, numericValue, referenceLow, referenceHigh);
    }

    public boolean isPanic() {
        return "PANIC_LOW".equals(abnormalFlag) || "PANIC_HIGH".equals(abnormalFlag);
    }

    public void recordCriticalCall(String toWhom) {
        this.criticalCalledAt = Instant.now();
        this.criticalCalledTo = toWhom;
    }

    public void verify(UUID verifier) {
        if (isPanic() && criticalCalledAt == null) {
            throw new IllegalStateException(
                    "A panic value cannot be released until the clinician has been told and the call recorded.");
        }
        if (verifier.equals(enteredBy) && isPanic()) {
            throw new IllegalStateException("A panic value must be verified by a second person.");
        }
        this.verifiedBy = verifier;
        this.verifiedAt = Instant.now();
        this.status = "VERIFIED";
    }

    public UUID getId() { return id; }
    public UUID getLabOrderId() { return labOrderId; }
    public String getAnalyteCode() { return analyteCode; }
    public String getAnalyteName() { return analyteName; }
    public BigDecimal getNumericValue() { return numericValue; }
    public String getTextValue() { return textValue; }
    public String getUnit() { return unit; }
    public String getAbnormalFlag() { return abnormalFlag; }
    public String getStatus() { return status; }
    public Instant getVerifiedAt() { return verifiedAt; }
    public UUID getVerifiedBy() { return verifiedBy; }
    public Instant getCriticalCalledAt() { return criticalCalledAt; }
    public String getSource() { return source; }
}
