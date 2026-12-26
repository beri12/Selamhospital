package health.selam.hms.radiology.exams;

import com.fasterxml.jackson.databind.ObjectMapper;
import health.selam.hms.common.events.EventMessage;
import health.selam.hms.common.events.InvalidEventException;
import health.selam.hms.radiology.exams.ExamDtos.IncomingOrder;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Set;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Imaging orders arrive from the clinical service's OrderPlaced events.
 * Other order types and other clinical events are skipped. Unreadable events
 * go to the dead letter topic through the shared error handler.
 */
@Component
public class ClinicalOrderConsumer {

    private static final Set<String> PRIORITIES = Set.of("ROUTINE", "URGENT", "STAT");

    private final ExamService exams;
    private final ObjectMapper mapper;

    public ClinicalOrderConsumer(ExamService exams, ObjectMapper mapper) {
        this.exams = exams;
        this.mapper = mapper;
    }

    @KafkaListener(id = "radiology-clinical-orders", topics = "${selam.radiology.orders-topic:selam.clinical}")
    public void onClinical(ConsumerRecord<String, String> message) {
        if (!EventMessage.type(message).equals("OrderPlaced")) {
            return;
        }
        EventMessage e = EventMessage.read(message, mapper);
        if (!"IMAGING".equals(e.text("orderType", 30))) {
            return;
        }
        e.requireVersion("2", "is not a version radiology reads; it needs the ordering clinician.");
        String priority = e.text("priority", 20);
        if (!PRIORITIES.contains(priority)) {
            throw new InvalidEventException("OrderPlaced has an unknown priority: " + priority);
        }
        Instant orderedAt;
        try {
            orderedAt = Instant.parse(e.text("orderedAt", 40));
        } catch (DateTimeParseException ex) {
            throw new InvalidEventException("OrderPlaced has an unreadable orderedAt");
        }
        exams.receive(new IncomingOrder(e.uuid("orderId"), e.uuid("encounterId"), e.uuid("organizationId"),
                e.uuid("facilityId"), e.uuid("patientId"), e.text("itemCode", 60), priority, e.uuid("orderedBy"),
                e.optionalText("orderedByName", 160), orderedAt, e.optionalText("instructions", 500)));
    }
}
