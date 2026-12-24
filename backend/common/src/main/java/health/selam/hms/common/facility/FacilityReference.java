package health.selam.hms.common.facility;

import java.util.UUID;

/**
 * A facility as a service other than the organisation service knows it.
 * {@code timeZone} is null for rows kept before time zones were copied; the
 * next event for the facility fills it.
 */
public record FacilityReference(UUID facilityId, UUID organizationId, UUID parentId, String code, String name,
                                String type, String status, String timeZone) {

    public boolean active() {
        return "ACTIVE".equals(status);
    }
}
