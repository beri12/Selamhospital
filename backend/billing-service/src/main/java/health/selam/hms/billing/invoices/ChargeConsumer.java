package health.selam.hms.billing.invoices;

import com.fasterxml.jackson.databind.ObjectMapper;
import health.selam.hms.billing.BillingDay;
import health.selam.hms.billing.invoices.InvoiceDtos.Charge;
import health.selam.hms.common.events.EventMessage;
import health.selam.hms.common.events.InvalidEventException;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Charges from the services that do the work: a laboratory test when it is
 * ordered, a medicine when a pharmacist verifies it. The service code billed is the
 * lab test's or the medicine's code, which the organisation's catalogue uses
 * for the same service. Each source is billed once.
 */
@Component
public class ChargeConsumer {

    public static final String CLINICAL_ORDER = "CLINICAL_ORDER";
    /** A prescribed medicine, billed when verified; its source is the prescription item. */
    public static final String PRESCRIPTION_ITEM = "PRESCRIPTION_ITEM";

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

    /**
     * A medicine is charged when a pharmacist verifies it, for the quantity prescribed, so the patient can pay
     * before it is given out (brief workflow 3). Given out in two goes, it is still one charge.
     */
    @KafkaListener(id = "billing-dispensing", topics = "${selam.billing.pharmacy-topic:selam.pharmacy}")
    @Transactional
    public void onPharmacy(ConsumerRecord<String, String> message) {
        String type = EventMessage.type(message);
        if (type.equals("PrescriptionItemRejected")) {
            EventMessage e = EventMessage.read(message, mapper);
            e.requireVersion("1", "is not a version billing reads.");
            invoices.withdraw(PRESCRIPTION_ITEM, e.uuid("prescriptionItemId"));
            return;
        }
        if (!type.equals("MedicationVerified")) {
            return;
        }
        EventMessage e = EventMessage.read(message, mapper);
        e.requireVersion("1", "is not a version billing reads.");
        UUID org = e.uuid("organizationId");
        UUID facility = e.uuid("facilityId");
        Instant at = instant(e, "verifiedAt");
        BigDecimal quantity = e.decimal("quantity");
        if (quantity.signum() <= 0 || quantity.scale() > 3 || quantity.precision() - quantity.scale() > 7) {
            throw new InvalidEventException("MedicationVerified has a quantity out of range");
        }
        invoices.capture(new Charge(PRESCRIPTION_ITEM, e.uuid("prescriptionItemId"), org, facility,
                e.uuid("patientId"), e.uuid("encounterId"), e.text("medicineCode", 60),
                e.optionalText("medicineName", 255), quantity, day.dateAt(org, facility, at),
                e.optionalUuid("verifiedBy"), e.optionalText("verifiedByName", 160), at));
    }

    private static Instant instant(EventMessage e, String field) {
        try {
            return Instant.parse(e.text(field, 40));
        } catch (DateTimeParseException ex) {
            throw new InvalidEventException(e.type() + " has an unreadable " + field);
        }
    }
}
