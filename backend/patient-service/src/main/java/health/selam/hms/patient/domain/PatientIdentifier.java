package health.selam.hms.patient.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "patient_identifiers")
public class PatientIdentifier {

    @Id
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "patient_id", nullable = false)
    private Patient patient;

    @Column(name = "facility_id")
    private UUID facilityId;

    @Enumerated(EnumType.STRING)
    @Column(name = "identifier_type", nullable = false, length = 40)
    private IdentifierType identifierType;

    @Column(name = "identifier_value", nullable = false, length = 120)
    private String identifierValue;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected PatientIdentifier() {}

    public PatientIdentifier(UUID id, UUID facilityId, IdentifierType type, String value) {
        this.id = id;
        this.facilityId = facilityId;
        this.identifierType = type;
        this.identifierValue = value;
        this.createdAt = Instant.now();
    }

    void attachTo(Patient patient) {
        this.patient = patient;
    }

    public UUID getId() { return id; }
    public UUID getFacilityId() { return facilityId; }
    public IdentifierType getIdentifierType() { return identifierType; }
    public String getIdentifierValue() { return identifierValue; }
    public Instant getCreatedAt() { return createdAt; }
}
