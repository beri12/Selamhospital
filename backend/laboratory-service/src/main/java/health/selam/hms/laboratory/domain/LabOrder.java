package health.selam.hms.laboratory.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "lab_orders")
public class LabOrder {

    @Id
    private UUID id;

    @Column(name = "organization_id", nullable = false)
    private UUID organizationId;

    @Column(name = "facility_id", nullable = false)
    private UUID facilityId;

    @Column(name = "patient_id", nullable = false)
    private UUID patientId;

    @Column(name = "encounter_id", nullable = false)
    private UUID encounterId;

    @Column(name = "clinical_order_id")
    private UUID clinicalOrderId;

    @Column(name = "ordering_clinician_id", nullable = false)
    private UUID orderingClinicianId;

    @Column(name = "panel_code", nullable = false, length = 60)
    private String panelCode;

    @Column(name = "panel_name", nullable = false, length = 255)
    private String panelName;

    @Column(name = "priority", nullable = false, length = 20)
    private String priority;

    @Column(name = "status", nullable = false, length = 30)
    private String status;

    @Column(name = "ordered_at", nullable = false)
    private Instant orderedAt;

    protected LabOrder() {}

    public static LabOrder fromClinicalOrder(UUID id, UUID organizationId, UUID facilityId, UUID patientId,
                                             UUID encounterId, UUID clinicalOrderId, UUID clinicianId,
                                             String panelCode, String panelName, String priority) {
        LabOrder o = new LabOrder();
        o.id = id;
        o.organizationId = organizationId;
        o.facilityId = facilityId;
        o.patientId = patientId;
        o.encounterId = encounterId;
        o.clinicalOrderId = clinicalOrderId;
        o.orderingClinicianId = clinicianId;
        o.panelCode = panelCode;
        o.panelName = panelName;
        o.priority = priority;
        o.status = "AWAITING_COLLECTION";
        o.orderedAt = Instant.now();
        return o;
    }

    public void markCollected() {
        this.status = "COLLECTED";
    }

    public void markResulted() {
        this.status = "RESULTED";
    }

    public void markReleased() {
        this.status = "RELEASED";
    }

    public UUID getId() { return id; }
    public UUID getOrganizationId() { return organizationId; }
    public UUID getFacilityId() { return facilityId; }
    public UUID getPatientId() { return patientId; }
    public UUID getEncounterId() { return encounterId; }
    public UUID getOrderingClinicianId() { return orderingClinicianId; }
    public String getPanelCode() { return panelCode; }
    public String getPanelName() { return panelName; }
    public String getPriority() { return priority; }
    public String getStatus() { return status; }
    public Instant getOrderedAt() { return orderedAt; }
}
