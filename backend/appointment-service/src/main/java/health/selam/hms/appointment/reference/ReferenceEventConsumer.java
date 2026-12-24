package health.selam.hms.appointment.reference;

import com.fasterxml.jackson.databind.ObjectMapper;
import health.selam.hms.common.events.EventMessage;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Keeps the department and staff copies from the organisation service's
 * DepartmentChanged and identity's StaffChanged. Both carry the whole state
 * and are published to compacted topics, read from the beginning. Unreadable
 * events go to the dead letter topic through the shared error handler
 * (health.selam.hms.common.facility.FacilityEventErrorHandling).
 */
@Component
public class ReferenceEventConsumer {

    private static final Logger log = LoggerFactory.getLogger(ReferenceEventConsumer.class);

    private final References references;
    private final ObjectMapper mapper;

    public ReferenceEventConsumer(References references, ObjectMapper mapper) {
        this.references = references;
        this.mapper = mapper;
    }

    @KafkaListener(id = "appointment-department-reference", topics = "${selam.appointment.department-topic:selam.department}")
    public void onDepartment(ConsumerRecord<String, String> message) {
        if (!EventMessage.type(message).equals("DepartmentChanged")) {
            return;
        }
        EventMessage e = EventMessage.read(message, mapper);
        e.requireVersion("1", "is not a version this service reads.");
        DepartmentReference d = new DepartmentReference(e.uuid("departmentId"), e.uuid("organizationId"),
                e.uuid("facilityId"), e.text("code", 40), e.text("name", 160), e.text("type", 30),
                e.text("status", 20));
        if (!references.apply(d, e.occurredAt())) {
            log.info("Department {} event from {} is older than the state held", d.departmentId(), e.occurredAt());
        }
    }

    @KafkaListener(id = "appointment-staff-reference", topics = "${selam.appointment.staff-topic:selam.staff}")
    public void onStaff(ConsumerRecord<String, String> message) {
        if (!EventMessage.type(message).equals("StaffChanged")) {
            return;
        }
        EventMessage e = EventMessage.read(message, mapper);
        e.requireVersion("1", "is not a version this service reads.");
        UUID userId = e.uuid("userId");
        StaffReference s = new StaffReference(userId, e.uuid("organizationId"), e.text("fullName", 200),
                e.textList("roles", 40), e.uuidList("facilityIds"), e.text("status", 20));
        if (!references.apply(s, e.occurredAt())) {
            log.info("Staff {} event from {} is older than the state held", userId, e.occurredAt());
        }
    }
}
