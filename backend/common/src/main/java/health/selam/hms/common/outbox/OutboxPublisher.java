package health.selam.hms.common.outbox;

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

    @Scheduled(fixedDelayString = "${selam.events.publish-interval-ms:2000}")
    @Transactional
    public void publishPending() {
        List<OutboxEvent> pending = repository.findUnpublished(PageRequest.of(0, BATCH));
        for (OutboxEvent event : pending) {
            String topic = topicPrefix + "." + event.getAggregateType().toLowerCase();
            try {
                kafka.send(topic, event.getAggregateId().toString(), event.getPayload()).get();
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
