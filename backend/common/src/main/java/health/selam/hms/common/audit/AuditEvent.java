package health.selam.hms.common.audit;

import java.time.Instant;
import java.util.UUID;

/** What the audit service stores for every sensitive read or change. */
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
        Instant occurredAt) {}
