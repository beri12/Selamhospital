package health.selam.hms.laboratory.orders;

import com.fasterxml.jackson.databind.ObjectMapper;
import health.selam.hms.common.events.EventMessage;
import health.selam.hms.common.events.InvalidEventException;
import health.selam.hms.laboratory.orders.LabDtos.IncomingOrder;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Set;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Laboratory orders arrive from the clinical service's OrderPlaced events.
 * Other order types and other clinical events are skipped. Unreadable events
 * go to the dead letter topic through the shared error handler.
 */
@Component
public class ClinicalOrderConsumer {

    private static final Set<String> PRIORITIES = Set.of("ROUTINE", "URGENT", "STAT");

    private final LabService lab;
    private final ObjectMapper mapper;

    public ClinicalOrderConsumer(LabService lab, ObjectMapper mapper) {
        this.lab = lab;
        this.mapper = mapper;
    }

    @KafkaListener(id = "laboratory-clinical-orders", topics = "${selam.laboratory.orders-topic:selam.clinical}")
    public void onClinical(ConsumerRecord<String, String> message) {
        if (!EventMessage.type(message).equals("OrderPlaced")) {
            return;
        }
        EventMessage e = EventMessage.read(message, mapper);
        if (!"LABORATORY".equals(e.text("orderType", 30))) {
            return;
        }
        e.requireVersion("2", "is not a version the laboratory reads; it needs the ordering clinician.");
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
        lab.receive(new IncomingOrder(e.uuid("orderId"), e.uuid("encounterId"), e.uuid("organizationId"),
                e.uuid("facilityId"), e.uuid("patientId"), e.text("itemCode", 60), priority, e.uuid("orderedBy"),
                e.optionalText("orderedByName", 160), orderedAt, e.optionalText("clinicalIndication", 500),
                e.optionalText("instructions", 500)));
    }
}
