package health.selam.hms.identity.service;

import health.selam.hms.common.audit.AuditEvent;
import health.selam.hms.common.audit.AuditSink;
import java.time.Instant;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;

/**
 * Security events that happen before anyone is authenticated, or that concern
 * another user, go straight to the audit trail with explicit actor and tenant.
 */
@Component
public class SecurityEvents {

    private final AuditSink sink;

    public SecurityEvents(AuditSink sink) {
        this.sink = sink;
    }

    public void record(String action, UUID actorId, UUID organizationId, UUID facilityId, UUID subjectUserId) {
        if (organizationId == null) {
            return; // nothing to attribute it to; the login attempt row still records it
        }
        sink.accept(new AuditEvent(UUID.randomUUID(), actorId, organizationId, facilityId, action, "user",
                subjectUserId == null ? null : subjectUserId.toString(), "security", false, "identity-service",
                MDC.get("correlationId"), null, null, Instant.now(), AuditEvent.SUCCEEDED));
    }
}
