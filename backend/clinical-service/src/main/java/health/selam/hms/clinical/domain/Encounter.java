package health.selam.hms.clinical.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;

/**
 * An encounter is one episode of care. It is the parent of notes, diagnoses,
 * vital signs and orders, and it is the unit that gets signed.
 */
@Entity
@Table(name = "encounters")
public class Encounter {

    @Id
    private UUID id;

    @Column(name = "organization_id", nullable = false, updatable = false)
    private UUID organizationId;

    @Column(name = "facility_id", nullable = false, updatable = false)
    private UUID facilityId;

    @Column(name = "patient_id", nullable = false, updatable = false)
    private UUID patientId;

    @Column(name = "appointment_id")
    private UUID appointmentId;

    @Column(name = "clinician_id", nullable = false)
    private UUID clinicianId;

    @Enumerated(EnumType.STRING)
    @Column(name = "encounter_type", nullable = false, length = 30)
    private EncounterType encounterType;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 30)
    private EncounterStatus status;

    @Column(name = "presenting_complaint", length = 500)
    private String presentingComplaint;

    @Column(name = "started_at", nullable = false)
    private Instant startedAt;

    @Column(name = "ended_at")
    private Instant endedAt;

    @Column(name = "signed_at")
    private Instant signedAt;

    @Column(name = "signed_by")
    private UUID signedBy;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    protected Encounter() {}

    public static Encounter start(UUID id, UUID organizationId, UUID facilityId, UUID patientId,
                                  UUID appointmentId, UUID clinicianId, EncounterType type, String complaint) {
        Encounter e = new Encounter();
        e.id = id;
        e.organizationId = organizationId;
        e.facilityId = facilityId;
        e.patientId = patientId;
        e.appointmentId = appointmentId;
        e.clinicianId = clinicianId;
        e.encounterType = type;
        e.presentingComplaint = complaint;
        e.status = EncounterStatus.IN_PROGRESS;
        e.startedAt = Instant.now();
        return e;
    }

    public void updateComplaint(String complaint) {
        requireOpen();
        this.presentingComplaint = complaint;
    }

    /**
     * Signing closes the encounter. After this point a change is only possible
     * as an addendum, which is a new document that points at this one.
     */
    public void sign(UUID clinicianId) {
        requireOpen();
        this.status = EncounterStatus.SIGNED;
        this.signedBy = clinicianId;
        this.signedAt = Instant.now();
        this.endedAt = this.signedAt;
    }

    public boolean isSigned() {
        return status == EncounterStatus.SIGNED;
    }

    private void requireOpen() {
        if (status != EncounterStatus.IN_PROGRESS) {
            throw new IllegalStateException("This encounter is " + status + " and can no longer be edited.");
        }
    }

    public UUID getId() { return id; }
    public UUID getOrganizationId() { return organizationId; }
    public UUID getFacilityId() { return facilityId; }
    public UUID getPatientId() { return patientId; }
    public UUID getAppointmentId() { return appointmentId; }
    public UUID getClinicianId() { return clinicianId; }
    public EncounterType getEncounterType() { return encounterType; }
    public EncounterStatus getStatus() { return status; }
    public String getPresentingComplaint() { return presentingComplaint; }
    public Instant getStartedAt() { return startedAt; }
    public Instant getEndedAt() { return endedAt; }
    public Instant getSignedAt() { return signedAt; }
    public UUID getSignedBy() { return signedBy; }
}
