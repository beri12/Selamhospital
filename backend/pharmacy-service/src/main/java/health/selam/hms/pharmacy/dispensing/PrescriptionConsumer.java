package health.selam.hms.pharmacy.dispensing;

import com.fasterxml.jackson.databind.ObjectMapper;
import health.selam.hms.common.events.EventMessage;
import health.selam.hms.common.events.InvalidEventException;
import health.selam.hms.pharmacy.dispensing.DispensingDtos.IncomingPrescription;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Set;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Medication orders arrive from the clinical service's OrderPlaced events.
 * Other order types are skipped. An unreadable event goes to the dead letter
 * topic through the shared error handler.
 */
@Component
public class PrescriptionConsumer {

    private static final Set<String> PRIORITIES = Set.of("ROUTINE", "URGENT", "STAT");

    private final DispensingService dispensing;
    private final ObjectMapper mapper;

    public PrescriptionConsumer(DispensingService dispensing, ObjectMapper mapper) {
        this.dispensing = dispensing;
        this.mapper = mapper;
    }

    @KafkaListener(id = "pharmacy-clinical-orders", topics = "${selam.pharmacy.orders-topic:selam.clinical}")
    public void onClinical(ConsumerRecord<String, String> message) {
        if (!EventMessage.type(message).equals("OrderPlaced")) {
            return;
        }
        EventMessage e = EventMessage.read(message, mapper);
        if (!"MEDICATION".equals(e.text("orderType", 30))) {
            return;
        }
        e.requireVersion("2", "is not a version the pharmacy reads; it needs the prescriber and the dose.");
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
        BigDecimal quantity;
        try {
            quantity = new BigDecimal(e.text("quantity", 20));
        } catch (NumberFormatException ex) {
            throw new InvalidEventException("OrderPlaced has an unreadable quantity");
        }
        if (quantity.signum() <= 0 || quantity.scale() > 3 || quantity.precision() - quantity.scale() > 7) {
            throw new InvalidEventException("OrderPlaced has a quantity out of range");
        }
        String days = e.optionalText("durationDays", 6);
        Integer durationDays;
        try {
            durationDays = days == null ? null : Integer.valueOf(days);
        } catch (NumberFormatException ex) {
            throw new InvalidEventException("OrderPlaced has an unreadable durationDays");
        }
        dispensing.receive(new IncomingPrescription(e.uuid("orderId"), e.uuid("encounterId"), e.uuid("organizationId"),
                e.uuid("facilityId"), e.uuid("patientId"), e.text("itemCode", 60), e.optionalText("itemName", 255),
                e.text("dose", 120), e.optionalText("route", 40), e.text("frequency", 120), durationDays, quantity,
                e.optionalText("instructions", 500), priority, e.optionalText("safetyOverrideReason", 500),
                e.uuid("orderedBy"), e.optionalText("orderedByName", 160), orderedAt));
    }
}
