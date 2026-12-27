package health.selam.hms.notification.staff;

import com.fasterxml.jackson.databind.ObjectMapper;
import health.selam.hms.common.events.EventMessage;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** Keeps the staff copy from identity's StaffChanged, which carries the whole state on a compacted topic. */
@Component
public class StaffEventConsumer {

    private final StaffStore staff;
    private final ObjectMapper mapper;

    public StaffEventConsumer(StaffStore staff, ObjectMapper mapper) {
        this.staff = staff;
        this.mapper = mapper;
    }

    @KafkaListener(id = "notification-staff-reference", topics = "${selam.notification.staff-topic:selam.staff}")
    public void onStaff(ConsumerRecord<String, String> message) {
        if (!EventMessage.type(message).equals("StaffChanged")) {
            return;
        }
        EventMessage e = EventMessage.read(message, mapper);
        e.requireVersion("1", "is not a version this service reads.");
        staff.apply(e.uuid("organizationId"), new Colleague(e.uuid("userId"), e.text("fullName", 200),
                e.textList("roles", 40), e.uuidList("facilityIds"), e.text("status", 20)), e.occurredAt());
    }
}
