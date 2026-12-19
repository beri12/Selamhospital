package health.selam.hms.patient.facility;

import java.util.UUID;

/** A facility as the patient service knows it. */
public record FacilityReference(UUID facilityId, UUID organizationId, UUID parentId, String code, String name,
                                String type, String status) {

    public boolean active() {
        return "ACTIVE".equals(status);
    }
}
