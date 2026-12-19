package health.selam.hms.clinical.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * An allergy is held against the patient, not the encounter, because it has to
 * be visible from every screen that can order or dispense a medicine.
 */
@Entity
@Table(name = "patient_allergies")
public class Allergy {

    @Id
    private UUID id;

    @Column(name = "patient_id", nullable = false)
    private UUID patientId;

    @Column(name = "organization_id", nullable = false)
    private UUID organizationId;

    @Column(name = "substance", nullable = false, length = 160)
    private String substance;

    /** The class is what the interaction check uses, for example PENICILLIN or SULFONAMIDE. */
    @Column(name = "substance_class", length = 80)
    private String substanceClass;

    @Column(name = "reaction", length = 255)
    private String reaction;

    @Column(name = "severity", nullable = false, length = 30)
    private String severity;

    @Column(name = "recorded_by", nullable = false)
    private UUID recordedBy;

    @Column(name = "recorded_at", nullable = false)
    private Instant recordedAt;

    @Column(name = "active", nullable = false)
    private boolean active;

    protected Allergy() {}

    public Allergy(UUID id, UUID patientId, UUID organizationId, String substance, String substanceClass,
                   String reaction, String severity, UUID recordedBy) {
        this.id = id;
        this.patientId = patientId;
        this.organizationId = organizationId;
        this.substance = substance;
        this.substanceClass = substanceClass;
        this.reaction = reaction;
        this.severity = severity;
        this.recordedBy = recordedBy;
        this.recordedAt = Instant.now();
        this.active = true;
    }

    public boolean blocksPrescribing() {
        return active && ("ANAPHYLAXIS".equals(severity) || "SEVERE".equals(severity));
    }

    public UUID getId() { return id; }
    public UUID getPatientId() { return patientId; }
    public String getSubstance() { return substance; }
    public String getSubstanceClass() { return substanceClass; }
    public String getReaction() { return reaction; }
    public String getSeverity() { return severity; }
    public boolean isActive() { return active; }
}
