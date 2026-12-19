package health.selam.hms.clinical.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "vital_signs")
public class VitalSign {

    @Id
    private UUID id;

    @Column(name = "encounter_id", nullable = false)
    private UUID encounterId;

    @Column(name = "patient_id", nullable = false)
    private UUID patientId;

    @Column(name = "organization_id", nullable = false)
    private UUID organizationId;

    @Column(name = "measurement_type", nullable = false, length = 40)
    private String measurementType;

    @Column(name = "measurement_value", nullable = false, precision = 12, scale = 4)
    private BigDecimal value;

    @Column(name = "unit", nullable = false, length = 30)
    private String unit;

    @Column(name = "abnormal_flag", length = 20)
    private String abnormalFlag;

    @Column(name = "measured_at", nullable = false)
    private Instant measuredAt;

    @Column(name = "recorded_by", nullable = false)
    private UUID recordedBy;

    protected VitalSign() {}

    public VitalSign(UUID id, UUID encounterId, UUID patientId, UUID organizationId, String type,
                     BigDecimal value, String unit, Instant measuredAt, UUID recordedBy) {
        this.id = id;
        this.encounterId = encounterId;
        this.patientId = patientId;
        this.organizationId = organizationId;
        this.measurementType = type;
        this.value = value;
        this.unit = unit;
        this.measuredAt = measuredAt;
        this.recordedBy = recordedBy;
        this.abnormalFlag = VitalSignRules.flagFor(type, value);
    }

    public UUID getId() { return id; }
    public String getMeasurementType() { return measurementType; }
    public BigDecimal getValue() { return value; }
    public String getUnit() { return unit; }
    public String getAbnormalFlag() { return abnormalFlag; }
    public Instant getMeasuredAt() { return measuredAt; }
    public UUID getRecordedBy() { return recordedBy; }
    public UUID getEncounterId() { return encounterId; }
    public UUID getPatientId() { return patientId; }
}
