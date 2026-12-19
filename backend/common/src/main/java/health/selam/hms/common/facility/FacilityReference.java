package health.selam.hms.common.facility;

import java.util.UUID;

/** A facility as a service other than the organisation service knows it. */
public record FacilityReference(UUID facilityId, UUID organizationId, UUID parentId, String code, String name,
                                String type, String status) {

    public boolean active() {
        return "ACTIVE".equals(status);
    }
}
