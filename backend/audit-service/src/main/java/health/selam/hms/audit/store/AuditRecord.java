package health.selam.hms.audit.store;

import java.time.Instant;
import java.util.UUID;

/** One stored row of the audit trail. before and after are JSON text, or null. */
public record AuditRecord(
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
        String outcome,
        Instant receivedAt) {}
