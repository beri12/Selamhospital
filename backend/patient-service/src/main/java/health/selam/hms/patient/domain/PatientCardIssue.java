package health.selam.hms.patient.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** One printed card. Rows are only ever added. */
@Entity
@Table(name = "patient_card_issues")
public class PatientCardIssue {

    @Id
    private UUID id;

    @Column(name = "organization_id", nullable = false)
    private UUID organizationId;

    @Column(name = "patient_id", nullable = false)
    private UUID patientId;

    @Column(name = "facility_id", nullable = false)
    private UUID facilityId;

    @Column(name = "issue_number", nullable = false)
    private int issueNumber;

    @Enumerated(EnumType.STRING)
    @Column(name = "reason", nullable = false, length = 30)
    private CardIssueReason reason;

    @Column(name = "master_identifier", nullable = false, length = 120)
    private String masterIdentifier;

    @Column(name = "mrn", length = 120)
    private String mrn;

    @Column(name = "issued_by", nullable = false)
    private UUID issuedBy;

    @Column(name = "issued_at", nullable = false)
    private Instant issuedAt;

    protected PatientCardIssue() {}

    public PatientCardIssue(UUID id, UUID organizationId, UUID patientId, UUID facilityId, int issueNumber,
                            CardIssueReason reason, String masterIdentifier, String mrn, UUID issuedBy,
                            Instant issuedAt) {
        this.id = id;
        this.organizationId = organizationId;
        this.patientId = patientId;
        this.facilityId = facilityId;
        this.issueNumber = issueNumber;
        this.reason = reason;
        this.masterIdentifier = masterIdentifier;
        this.mrn = mrn;
        this.issuedBy = issuedBy;
        this.issuedAt = issuedAt;
    }

    public UUID getId() { return id; }
    public UUID getOrganizationId() { return organizationId; }
    public UUID getPatientId() { return patientId; }
    public UUID getFacilityId() { return facilityId; }
    public int getIssueNumber() { return issueNumber; }
    public CardIssueReason getReason() { return reason; }
    public String getMasterIdentifier() { return masterIdentifier; }
    public String getMrn() { return mrn; }
    public UUID getIssuedBy() { return issuedBy; }
    public Instant getIssuedAt() { return issuedAt; }
}
