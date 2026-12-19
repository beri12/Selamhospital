package health.selam.hms.appointment.support;

import java.time.ZoneId;
import java.util.UUID;

/** The facility the signed-in user is working at, with its local time zone. */
public record Workplace(UUID organizationId, UUID facilityId, String facilityName, ZoneId zone, UUID userId) {}
