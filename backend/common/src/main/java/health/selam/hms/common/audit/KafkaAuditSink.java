package health.selam.hms.common.audit;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

/** Sends audit rows to the audit service topic. */
@Component
public class KafkaAuditSink implements AuditSink {

    private static final Logger log = LoggerFactory.getLogger(KafkaAuditSink.class);
    private static final String TOPIC = "selam.audit";

    private final KafkaTemplate<String, String> kafka;
    private final ObjectMapper mapper;

    public KafkaAuditSink(KafkaTemplate<String, String> kafka, ObjectMapper mapper) {
        this.kafka = kafka;
        this.mapper = mapper;
    }

    @Override
    public void accept(AuditEvent event) {
        try {
            kafka.send(TOPIC, event.resourceId(), mapper.writeValueAsString(event));
        } catch (Exception e) {
            // An audit write must never break care. It is logged locally and replayed by the agent.
            log.error("Audit row could not be published, action {} resource {}", event.action(), event.resourceId(), e);
        }
    }
}
