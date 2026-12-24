package health.selam.hms.common.audit;

import java.time.Instant;
import java.util.UUID;

/**
 * What the audit service stores for every sensitive read or change.
 *
 * {@code outcome} says whether the action went through: {@link #SUCCEEDED},
 * {@link #DENIED} when authorisation refused it, or {@link #FAILED} for any other
 * error. A refused attempt is recorded as well, because it is itself worth knowing.
 */
public record AuditEvent(
        UUID id,
        UUID userId,
        UUID organizationId,
        UUID facilityId,
        String action,
        String resourceType,
        String resourceId,
        String purpose,
        boolean breakGlass,
        String sourceApplication,
        String correlationId,
        String beforeValue,
        String afterValue,
        Instant occurredAt,
        String outcome) {

    public static final String SUCCEEDED = "SUCCEEDED";
    public static final String DENIED = "DENIED";
    public static final String FAILED = "FAILED";
}
