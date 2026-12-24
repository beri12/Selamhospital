package health.selam.hms.billing.invoices;

import health.selam.hms.billing.invoices.InvoiceStore.Invoice;
import health.selam.hms.billing.invoices.InvoiceStore.Line;
import health.selam.hms.common.outbox.OutboxRecorder;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Tells the services that wait on payment that an invoice's charges are settled, with {@code ChargesCleared}:
 * {@code PAID} when the invoice is paid in full, {@code DEFERRED} when someone with billing.approve released them
 * before payment. The event names every charge on the invoice by its source, so the pharmacy can find the
 * medicines it may now give out. Recorded in the same transaction as the payment or deferral.
 */
@Component
public class Clearance {

    public static final String PAID = "PAID";
    public static final String DEFERRED = "DEFERRED";

    private final InvoiceStore store;
    private final OutboxRecorder outbox;

    public Clearance(InvoiceStore store, OutboxRecorder outbox) {
        this.store = store;
        this.outbox = outbox;
    }

    /** The number of charges named. */
    public int record(Invoice invoice, String basis, String reason, String byName, Instant at) {
        List<Map<String, Object>> charges = new ArrayList<>();
        for (Line line : store.lines(invoice.id())) {
            if (line.sourceId() == null) {
                continue;
            }
            Map<String, Object> c = new LinkedHashMap<>();
            c.put("sourceType", line.sourceType());
            c.put("sourceId", line.sourceId().toString());
            c.put("serviceCode", line.serviceCode());
            charges.add(c);
        }
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("invoiceId", invoice.id().toString());
        event.put("invoiceNumber", invoice.invoiceNumber());
        event.put("organizationId", invoice.organizationId().toString());
        event.put("facilityId", invoice.facilityId().toString());
        event.put("patientId", invoice.patientId().toString());
        event.put("basis", basis);
        event.put("reason", reason);
        event.put("clearedByName", byName);
        event.put("clearedAt", at.toString());
        event.put("charges", charges);
        outbox.record(InvoiceService.AGGREGATE, invoice.id(), "ChargesCleared", 1, event, invoice.organizationId(),
                invoice.facilityId());
        return charges.size();
    }
}
