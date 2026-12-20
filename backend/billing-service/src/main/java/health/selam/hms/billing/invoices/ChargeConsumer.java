package health.selam.hms.billing.invoices;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import health.selam.hms.billing.BillingDay;
import health.selam.hms.billing.invoices.InvoiceDtos.Charge;
import health.selam.hms.common.events.EventMessage;
import health.selam.hms.common.events.InvalidEventException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Charges from the services that do the work: a laboratory test when it is
 * ordered, a medicine when it is given out. The service code billed is the
 * lab test's or the medicine's code, which the organisation's catalogue uses
 * for the same service. Each source is billed once.
 */
@Component
public class ChargeConsumer {

    public static final String CLINICAL_ORDER = "CLINICAL_ORDER";
    public static final String DISPENSING = "DISPENSING";

    private final InvoiceService invoices;
    private final BillingDay day;
    private final ObjectMapper mapper;

    public ChargeConsumer(InvoiceService invoices, BillingDay day, ObjectMapper mapper) {
        this.invoices = invoices;
        this.day = day;
        this.mapper = mapper;
    }

    @KafkaListener(id = "billing-clinical-orders", topics = "${selam.billing.orders-topic:selam.clinical}")
    public void onClinical(ConsumerRecord<String, String> message) {
        if (!EventMessage.type(message).equals("OrderPlaced")) {
            return;
        }
        EventMessage e = EventMessage.read(message, mapper);
        // Medicines are billed when given out, not when prescribed; imaging has no department here yet.
        if (!"LABORATORY".equals(e.text("orderType", 30))) {
            return;
        }
        e.requireVersion("2", "is not a version billing reads.");
        UUID org = e.uuid("organizationId");
        UUID facility = e.uuid("facilityId");
        Instant at = instant(e, "orderedAt");
        invoices.capture(new Charge(CLINICAL_ORDER, e.uuid("orderId"), org, facility, e.uuid("patientId"),
                e.uuid("encounterId"), e.text("itemCode", 60), e.optionalText("itemName", 255), BigDecimal.ONE,
                day.dateAt(org, facility, at), e.uuid("orderedBy"), e.optionalText("orderedByName", 160), at));
    }

    @KafkaListener(id = "billing-dispensing", topics = "${selam.billing.pharmacy-topic:selam.pharmacy}")
    @Transactional
    public void onPharmacy(ConsumerRecord<String, String> message) {
        if (!EventMessage.type(message).equals("MedicationDispensed")) {
            return;
        }
        EventMessage e = EventMessage.read(message, mapper);
        e.requireVersion("1", "is not a version billing reads.");
        UUID dispensing = e.uuid("dispensingId");
        UUID org = e.uuid("organizationId");
        UUID facility = e.uuid("facilityId");
        UUID patient = e.uuid("patientId");
        UUID encounter = e.uuid("encounterId");
        Instant at = instant(e, "dispensedAt");
        List<JsonNode> lines = e.objectList("lines");
        if (lines.isEmpty()) {
            throw new InvalidEventException("MedicationDispensed has no lines");
        }
        List<Charge> charges = new ArrayList<>();
        for (JsonNode line : lines) {
            UUID item = uuid(line, "prescriptionItemId");
            String code = text(line, "medicineCode", 60, true);
            BigDecimal quantity;
            try {
                quantity = new BigDecimal(text(line, "quantity", 20, true));
            } catch (NumberFormatException ex) {
                throw new InvalidEventException("MedicationDispensed has an unreadable quantity");
            }
            if (quantity.signum() <= 0 || quantity.scale() > 3 || quantity.precision() - quantity.scale() > 7) {
                throw new InvalidEventException("MedicationDispensed has a quantity out of range");
            }
            // One charge per item per dispensing: a medicine given in two goes is billed twice, once for each.
            UUID source = UUID.nameUUIDFromBytes((dispensing + "/" + item).getBytes(StandardCharsets.UTF_8));
            charges.add(new Charge(DISPENSING, source, org, facility, patient, encounter, code,
                    text(line, "medicineName", 255, false), quantity, day.dateAt(org, facility, at), null, null, at));
        }
        charges.forEach(invoices::capture);
    }

    private static Instant instant(EventMessage e, String field) {
        try {
            return Instant.parse(e.text(field, 40));
        } catch (DateTimeParseException ex) {
            throw new InvalidEventException(e.type() + " has an unreadable " + field);
        }
    }

    private static UUID uuid(JsonNode line, String field) {
        try {
            return UUID.fromString(text(line, field, 36, true));
        } catch (IllegalArgumentException ex) {
            throw new InvalidEventException("A dispensed line's " + field + " is not an identifier.");
        }
    }

    private static String text(JsonNode line, String field, int max, boolean required) {
        JsonNode v = line.get(field);
        if (v == null || v.isNull()) {
            if (required) {
                throw new InvalidEventException("A dispensed line has no " + field + ".");
            }
            return null;
        }
        if (!v.isTextual() || v.asText().isBlank() || v.asText().length() > max) {
            throw new InvalidEventException("A dispensed line's " + field + " is not text.");
        }
        return v.asText();
    }
}
