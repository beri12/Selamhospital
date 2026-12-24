package health.selam.hms.audit.consumer;

import health.selam.hms.audit.store.AuditRecord;
import health.selam.hms.audit.store.AuditStore;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Stores what every service writes to the audit topic. The offset is committed
 * only after the row is stored, so a crash between the two means the row comes
 * again and is recognised, never that it is lost.
 */
@Component
public class AuditConsumer {

    private static final Logger log = LoggerFactory.getLogger(AuditConsumer.class);

    private final AuditMessageParser parser;
    private final AuditStore store;

    public AuditConsumer(AuditMessageParser parser, AuditStore store) {
        this.parser = parser;
        this.store = store;
    }

    @KafkaListener(id = "audit-trail", topics = "${selam.audit.topic:selam.audit}",
            groupId = "${spring.kafka.consumer.group-id:audit-service}")
    public void onMessage(ConsumerRecord<String, String> message) {
        AuditRecord row = parser.parse(message.value());
        if (!store.storeOnce(row)) {
            log.debug("Audit row {} was already stored; redelivery ignored", row.id());
        }
    }
}
