package health.selam.hms.clinical.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "diagnoses")
public class Diagnosis {

    @Id
    private UUID id;

    @Column(name = "encounter_id", nullable = false)
    private UUID encounterId;

    @Column(name = "organization_id", nullable = false)
    private UUID organizationId;

    @Column(name = "coding_system", nullable = false, length = 40)
    private String codingSystem;

    @Column(name = "diagnosis_code", nullable = false, length = 40)
    private String code;

    @Column(name = "diagnosis_name", nullable = false, length = 255)
    private String name;

    @Column(name = "rank", nullable = false, length = 30)
    private String rank;

    @Column(name = "recorded_by", nullable = false)
    private UUID recordedBy;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected Diagnosis() {}

    public Diagnosis(UUID id, UUID encounterId, UUID organizationId, String codingSystem,
                     String code, String name, String rank, UUID recordedBy) {
        this.id = id;
        this.encounterId = encounterId;
        this.organizationId = organizationId;
        this.codingSystem = codingSystem;
        this.code = code;
        this.name = name;
        this.rank = rank;
        this.recordedBy = recordedBy;
        this.createdAt = Instant.now();
    }

    public UUID getId() { return id; }
    public UUID getEncounterId() { return encounterId; }
    public String getCodingSystem() { return codingSystem; }
    public String getCode() { return code; }
    public String getName() { return name; }
    public String getRank() { return rank; }
    public Instant getCreatedAt() { return createdAt; }
}
