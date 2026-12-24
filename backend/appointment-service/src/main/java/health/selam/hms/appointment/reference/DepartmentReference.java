package health.selam.hms.appointment.reference;

import java.util.UUID;

/** A department as the appointment service knows it, from the organisation service's events. */
public record DepartmentReference(UUID departmentId, UUID organizationId, UUID facilityId, String code, String name,
                                  String type, String status) {

    public boolean active() {
        return "ACTIVE".equals(status);
    }

    /** Clinics: the departments doctors hold sessions in and patients queue for. */
    public boolean clinical() {
        return "CLINICAL".equals(type);
    }
}
