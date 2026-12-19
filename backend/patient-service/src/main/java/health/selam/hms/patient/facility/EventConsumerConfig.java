package health.selam.hms.patient.facility;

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
 * An unreadable event goes straight to the dead letter topic with the reason in
 * its headers. Anything else, such as the database being down, is retried with
 * growing pauses until it succeeds: skipping a facility event would leave
 * registration refusing a facility that exists, or accepting one that closed.
 */
@Configuration
public class EventConsumerConfig {

    private static final Logger log = LoggerFactory.getLogger(EventConsumerConfig.class);

    @Bean
    DefaultErrorHandler eventErrorHandler(KafkaTemplate<String, String> kafka,
                                          @Value("${selam.events.dead-letter-topic:selam.dlq}") String deadLetter,
                                          @Value("${selam.events.retry-max-interval-ms:60000}") long maxInterval) {
        DeadLetterPublishingRecoverer recoverer = new DeadLetterPublishingRecoverer(kafka, (record, error) -> {
            log.error("Event at {}-{}@{} refused and sent to {}: {}", record.topic(), record.partition(),
                    record.offset(), deadLetter, error.getCause() != null ? error.getCause().getMessage()
                            : error.getMessage());
            return new TopicPartition(deadLetter, -1);
        });
        ExponentialBackOff backOff = new ExponentialBackOff(500, 2.0);
        backOff.setMaxInterval(maxInterval);
        DefaultErrorHandler handler = new DefaultErrorHandler(recoverer, backOff);
        handler.addNotRetryableExceptions(InvalidEventException.class);
        return handler;
    }
}
