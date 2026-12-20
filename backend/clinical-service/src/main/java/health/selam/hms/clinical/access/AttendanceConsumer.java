package health.selam.hms.clinical.access;

import com.fasterxml.jackson.databind.ObjectMapper;
import health.selam.hms.common.events.EventMessage;
import health.selam.hms.common.events.InvalidEventException;
import java.util.Set;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Queue tickets from the appointment service, so the care team knows who is
 * attending. Only identifiers and the status are kept.
 */
@Component
public class AttendanceConsumer {

    private static final Set<String> TYPES = Set.of("QueueTicketIssued", "QueueTicketCalled", "QueueTicketStarted",
            "QueueTicketServed", "QueueTicketAbandoned", "QueueTicketTriaged");
    private static final Set<String> STATUSES = Set.of("WAITING", "CALLED", "IN_ROOM", "SERVED", "ABANDONED");

    private final CareAccessStore store;
    private final ObjectMapper mapper;

    public AttendanceConsumer(CareAccessStore store, ObjectMapper mapper) {
        this.store = store;
        this.mapper = mapper;
    }

    @KafkaListener(id = "clinical-attendance", topics = "${selam.clinical.queue-topic:selam.queue}")
    public void onTicket(ConsumerRecord<String, String> message) {
        if (!TYPES.contains(EventMessage.type(message))) {
            return;
        }
        EventMessage e = EventMessage.read(message, mapper);
        e.requireVersion("1", "is not a version this service reads.");
        String status = e.text("status", 20);
        if (!STATUSES.contains(status)) {
            throw new InvalidEventException("Ticket status " + status + " is not one this service knows.");
        }
        store.attendance(e.uuid("ticketId"), e.uuid("organizationId"), e.uuid("facilityId"), e.uuid("patientId"),
                status, e.occurredAt());
    }
}
