package health.selam.hms.appointment.queue;

import com.fasterxml.jackson.databind.ObjectMapper;
import health.selam.hms.appointment.queue.QueueService.TriageRecorded;
import health.selam.hms.common.events.EventMessage;
import health.selam.hms.common.events.InvalidEventException;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Set;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * The clinical service is the record of triage: the nurse records the
 * assessment there, and the queue follows its TriageRecorded events. The
 * event carries identifiers and the level, nothing clinical. Unreadable
 * events go to the dead letter topic through the shared error handler.
 */
@Component
public class TriageEventConsumer {

    private static final Set<String> LEVELS = Set.of("RED", "ORANGE", "YELLOW", "GREEN", "BLUE");

    private final QueueService queue;
    private final ObjectMapper mapper;

    public TriageEventConsumer(QueueService queue, ObjectMapper mapper) {
        this.queue = queue;
        this.mapper = mapper;
    }

    @KafkaListener(id = "appointment-triage", topics = "${selam.appointment.triage-topic:selam.triage}")
    public void onTriage(ConsumerRecord<String, String> message) {
        if (!EventMessage.type(message).equals("TriageRecorded")) {
            return;
        }
        EventMessage e = EventMessage.read(message, mapper);
        e.requireVersion("1", "is not a version this service reads.");
        String level = e.text("level", 10);
        if (!LEVELS.contains(level)) {
            throw new InvalidEventException("TriageRecorded has an unknown level: " + level);
        }
        Instant assessedAt;
        try {
            assessedAt = Instant.parse(e.text("assessedAt", 40));
        } catch (DateTimeParseException ex) {
            throw new InvalidEventException("TriageRecorded has an unreadable assessedAt");
        }
        queue.applyTriage(new TriageRecorded(e.uuid("assessmentId"), e.uuid("organizationId"),
                e.uuid("facilityId"), e.uuid("patientId"), e.optionalUuid("ticketId"), level, assessedAt));
    }
}
