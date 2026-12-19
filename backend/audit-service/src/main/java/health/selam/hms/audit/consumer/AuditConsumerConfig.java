package health.selam.hms.audit.consumer;

import org.apache.kafka.common.TopicPartition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.ExponentialBackOff;

/**
 * What happens when a message cannot be stored.
 *
 * A message that is malformed will never store, so it goes straight to the dead
 * letter topic, with the original topic, partition, offset and the reason in
 * its headers. Anything else, such as the database being unreachable, is
 * retried with growing pauses for as long as it takes: the partition waits
 * rather than skipping a row, because a gap in the audit trail is worse than a
 * late one.
 */
@Configuration
public class AuditConsumerConfig {

    private static final Logger log = LoggerFactory.getLogger(AuditConsumerConfig.class);

    @Bean
    DefaultErrorHandler auditErrorHandler(KafkaTemplate<String, String> kafka,
                                          @Value("${selam.audit.dead-letter-topic:selam.dlq}") String deadLetter,
                                          @Value("${selam.audit.retry-max-interval-ms:60000}") long maxInterval) {
        DeadLetterPublishingRecoverer recoverer = new DeadLetterPublishingRecoverer(kafka,
                (record, error) -> {
                    log.error("Audit message at {}-{}@{} refused and sent to {}: {}", record.topic(),
                            record.partition(), record.offset(), deadLetter, rootMessage(error));
                    return new TopicPartition(deadLetter, -1);
                });
        ExponentialBackOff backOff = new ExponentialBackOff(500, 2.0);
        backOff.setMaxInterval(maxInterval);
        DefaultErrorHandler handler = new DefaultErrorHandler(recoverer, backOff);
        handler.addNotRetryableExceptions(InvalidAuditMessage.class);
        return handler;
    }

    private static String rootMessage(Throwable error) {
        Throwable t = error;
        while (t.getCause() != null && t.getCause() != t) {
            t = t.getCause();
        }
        return t.getMessage();
    }
}
