package health.selam.hms.common.outbox;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import health.selam.hms.common.tenant.TenantContext;
import java.time.Instant;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Call this inside the business transaction, never after it. */
@Service
public class OutboxRecorder {

    private final OutboxRepository repository;
    private final ObjectMapper objectMapper;

    public OutboxRecorder(OutboxRepository repository, ObjectMapper objectMapper) {
        this.repository = repository;
        this.objectMapper = objectMapper;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void record(String aggregateType, UUID aggregateId, String eventType, int version, Object payload) {
        TenantContext.Principal principal = TenantContext.require();
        record(aggregateType, aggregateId, eventType, version, payload, principal.organizationId(),
                principal.facilityId());
    }

    /**
     * For a change made in answer to another service's event, where no one is
     * signed in: the organisation and facility come from that event.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void record(String aggregateType, UUID aggregateId, String eventType, int version, Object payload,
                       UUID organizationId, UUID facilityId) {
        try {
            OutboxEvent event = new OutboxEvent(
                    UUID.randomUUID(), aggregateType, aggregateId, eventType, version,
                    organizationId, facilityId,
                    objectMapper.writeValueAsString(payload),
                    MDC.get("correlationId"), Instant.now());
            repository.save(event);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Event payload could not be serialised for " + eventType, e);
        }
    }
}
