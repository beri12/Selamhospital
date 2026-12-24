package health.selam.hms.common.outbox;

import java.nio.charset.StandardCharsets;
import org.apache.kafka.clients.producer.ProducerRecord;

import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Drains the outbox. Publication is at least once, so every consumer is written
 * to be idempotent. When the central broker is unreachable the rows simply stay
 * and are published when it returns, which is what keeps a branch working
 * during an outage.
 */
@Component
public class OutboxPublisher {

    private static final Logger log = LoggerFactory.getLogger(OutboxPublisher.class);
    private static final int BATCH = 200;

    private final OutboxRepository repository;
    private final KafkaTemplate<String, String> kafka;
    private final String topicPrefix;

    public OutboxPublisher(OutboxRepository repository, KafkaTemplate<String, String> kafka,
                           @Value("${selam.events.topic-prefix:selam}") String topicPrefix) {
        this.repository = repository;
        this.kafka = kafka;
        this.topicPrefix = topicPrefix;
    }

    /** Header names every consumer can rely on. The payload stays exactly what the producer recorded. */
    public static final String EVENT_ID = "selam_event_id";
    public static final String EVENT_TYPE = "selam_event_type";
    public static final String EVENT_VERSION = "selam_event_version";
    public static final String ORGANIZATION_ID = "selam_organization_id";
    public static final String OCCURRED_AT = "selam_occurred_at";
    public static final String CORRELATION_ID = "selam_correlation_id";

    /**
     * The message for one outbox row. Keyed by the aggregate, so every event of
     * one aggregate lands on one partition in order. The headers say what the
     * event is, so a consumer never has to guess the type from the payload's
     * shape.
     */
    static ProducerRecord<String, String> toRecord(String topic, OutboxEvent event) {
        ProducerRecord<String, String> record =
                new ProducerRecord<>(topic, event.getAggregateId().toString(), event.getPayload());
        header(record, EVENT_ID, event.getId().toString());
        header(record, EVENT_TYPE, event.getEventType());
        header(record, EVENT_VERSION, Integer.toString(event.getEventVersion()));
        header(record, ORGANIZATION_ID, event.getOrganizationId().toString());
        header(record, OCCURRED_AT, event.getOccurredAt().toString());
        if (event.getCorrelationId() != null) {
            header(record, CORRELATION_ID, event.getCorrelationId());
        }
        return record;
    }

    private static void header(ProducerRecord<String, String> record, String name, String value) {
        record.headers().add(name, value.getBytes(StandardCharsets.UTF_8));
    }

    @Scheduled(fixedDelayString = "${selam.events.publish-interval-ms:2000}")
    @Transactional
    public void publishPending() {
        List<OutboxEvent> pending = repository.findUnpublished(PageRequest.of(0, BATCH));
        for (OutboxEvent event : pending) {
            String topic = topicPrefix + "." + event.getAggregateType().toLowerCase();
            try {
                kafka.send(toRecord(topic, event)).get();
                event.markPublished(Instant.now());
            } catch (Exception e) {
                event.markAttempt();
                log.warn("Event {} could not be published to {}, attempt {}",
                        event.getEventType(), topic, event.getAttempts());
                break; // keep ordering, try again on the next run
            }
        }
    }
}
