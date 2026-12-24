package health.selam.hms.common.audit;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import health.selam.hms.common.outbox.OutboxEvent;
import health.selam.hms.common.outbox.OutboxRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.interceptor.TransactionAspectSupport;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Writes audit rows to the service's own outbox, from which the outbox publisher
 * sends them to the audit topic.
 *
 * This replaces a direct send to Kafka, which dropped the row whenever the
 * broker was unreachable and held the request for up to the producer's block
 * time. Now the row is a local insert: it is never lost once written, and a
 * broker outage never slows care.
 *
 * When the caller's transaction is live, the row joins it, so it is stored
 * exactly when the change it describes is stored (a sign-in, a lockout). When
 * there is no transaction, or the one in progress is already going to roll back
 * because the action failed, the row is written in a transaction of its own, so
 * a refused or failed attempt still reaches the trail.
 *
 * If the row cannot be written at all the exception propagates: an access that
 * cannot be audited is not completed.
 */
@Component
public class OutboxAuditSink implements AuditSink {

    static final String AGGREGATE_TYPE = "audit";
    static final String EVENT_TYPE = "AuditRecorded";

    private final OutboxRepository outbox;
    private final ObjectMapper mapper;
    private final TransactionTemplate ownTransaction;

    public OutboxAuditSink(OutboxRepository outbox, ObjectMapper mapper, PlatformTransactionManager transactions) {
        this.outbox = outbox;
        this.mapper = mapper;
        this.ownTransaction = new TransactionTemplate(transactions);
        this.ownTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Override
    public void accept(AuditEvent event) {
        OutboxEvent row = toOutbox(event);
        if (canJoinCurrentTransaction()) {
            outbox.save(row);
        } else {
            ownTransaction.executeWithoutResult(status -> outbox.save(row));
        }
    }

    OutboxEvent toOutbox(AuditEvent event) {
        if (event.organizationId() == null) {
            throw new IllegalArgumentException("An audit row needs the organisation it belongs to.");
        }
        try {
            return new OutboxEvent(event.id(), AGGREGATE_TYPE, event.id(), EVENT_TYPE, 1,
                    event.organizationId(), event.facilityId(), mapper.writeValueAsString(event),
                    event.correlationId(), event.occurredAt());
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Audit row could not be serialised for " + event.action(), e);
        }
    }

    private static boolean canJoinCurrentTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
            return false;
        }
        try {
            return !TransactionAspectSupport.currentTransactionStatus().isRollbackOnly();
        } catch (RuntimeException noDeclarativeTransaction) {
            return false;
        }
    }
}
