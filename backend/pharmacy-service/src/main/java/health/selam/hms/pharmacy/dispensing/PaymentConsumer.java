package health.selam.hms.pharmacy.dispensing;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import health.selam.hms.common.events.EventMessage;
import health.selam.hms.common.events.InvalidEventException;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Billing's {@code ChargesCleared}: an invoice paid in full, or its payment deferred by a billing supervisor.
 * The prescribed medicines on it may now be given out. Other charges on the invoice are not the pharmacy's.
 */
@Component
public class PaymentConsumer {

    /** Billing's source type for a verified medicine; the source is the prescription item. */
    static final String PRESCRIPTION_ITEM = "PRESCRIPTION_ITEM";
    private static final Set<String> BASES = Set.of("PAID", "DEFERRED");

    private final DispensingService dispensing;
    private final ObjectMapper mapper;

    public PaymentConsumer(DispensingService dispensing, ObjectMapper mapper) {
        this.dispensing = dispensing;
        this.mapper = mapper;
    }

    @KafkaListener(id = "pharmacy-payments", topics = "${selam.pharmacy.billing-topic:selam.billing}")
    public void onBilling(ConsumerRecord<String, String> message) {
        if (!EventMessage.type(message).equals("ChargesCleared")) {
            return;
        }
        EventMessage e = EventMessage.read(message, mapper);
        e.requireVersion("1", "is not a version the pharmacy reads.");
        String basis = e.text("basis", 20);
        if (!BASES.contains(basis)) {
            throw new InvalidEventException("ChargesCleared has an unknown basis");
        }
        String reason = e.optionalText("reason", 500);
        if ("DEFERRED".equals(basis) && reason == null) {
            throw new InvalidEventException("A deferral names its reason");
        }
        Instant at;
        try {
            at = Instant.parse(e.text("clearedAt", 40));
        } catch (DateTimeParseException ex) {
            throw new InvalidEventException("ChargesCleared has an unreadable clearedAt");
        }
        List<UUID> items = new ArrayList<>();
        for (JsonNode charge : e.objectList("charges")) {
            JsonNode type = charge.get("sourceType");
            JsonNode id = charge.get("sourceId");
            if (type == null || !PRESCRIPTION_ITEM.equals(type.asText()) || id == null) {
                continue;
            }
            try {
                items.add(UUID.fromString(id.asText()));
            } catch (IllegalArgumentException ex) {
                throw new InvalidEventException("A cleared charge's sourceId is not an identifier");
            }
        }
        if (items.isEmpty()) {
            return;
        }
        dispensing.paymentCleared(e.uuid("organizationId"), items, basis, e.optionalText("invoiceNumber", 60),
                e.optionalText("clearedByName", 160), at, reason);
    }
}
