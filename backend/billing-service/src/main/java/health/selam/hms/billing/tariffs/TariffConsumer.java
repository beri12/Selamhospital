package health.selam.hms.billing.tariffs;

import com.fasterxml.jackson.databind.ObjectMapper;
import health.selam.hms.billing.BillingRules.Tariff;
import health.selam.hms.common.events.EventMessage;
import health.selam.hms.common.events.InvalidEventException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Set;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Approved prices from the organisation service. Only approved tariffs are
 * published, so whatever is kept here is a price someone approved; a tariff
 * replaced by a newer one arrives as TariffClosed with its last day.
 */
@Component
public class TariffConsumer {

    private static final Logger log = LoggerFactory.getLogger(TariffConsumer.class);
    private static final Set<String> PAYERS = Set.of("CASH", "INSURANCE", "CORPORATE", "STAFF");

    private final TariffStore store;
    private final ObjectMapper mapper;

    public TariffConsumer(TariffStore store, ObjectMapper mapper) {
        this.store = store;
        this.mapper = mapper;
    }

    @KafkaListener(id = "billing-tariffs", topics = "${selam.billing.tariff-topic:selam.tariff}")
    @Transactional
    public void onTariff(ConsumerRecord<String, String> message) {
        String type = EventMessage.type(message);
        if (!type.equals("TariffApproved") && !type.equals("TariffClosed")) {
            return;
        }
        EventMessage e = EventMessage.read(message, mapper);
        e.requireVersion("1", "is not a version billing reads.");
        if (type.equals("TariffClosed")) {
            UUID id = e.uuid("tariffId");
            if (!store.closed(e.uuid("organizationId"), id, date(e, "effectiveTo"))) {
                log.warn("TariffClosed for tariff {}, which billing has not heard of; nothing to close", id);
            }
            return;
        }
        String payer = e.text("payerCategory", 20);
        if (!PAYERS.contains(payer)) {
            throw new InvalidEventException("TariffApproved has an unknown payer category: " + payer);
        }
        BigDecimal amount = e.decimal("amount");
        if (amount.signum() < 0 || amount.scale() > 4 || amount.precision() - amount.scale() > 15) {
            throw new InvalidEventException("TariffApproved has an amount out of range");
        }
        String currency = e.text("currency", 3);
        if (!currency.matches("[A-Z]{3}")) {
            throw new InvalidEventException("TariffApproved has an unreadable currency");
        }
        LocalDate from = date(e, "effectiveFrom");
        LocalDate to = e.optionalText("effectiveTo", 10) == null ? null : date(e, "effectiveTo");
        if (to != null && to.isBefore(from)) {
            throw new InvalidEventException("TariffApproved ends before it starts");
        }
        store.approved(e.uuid("organizationId"), e.uuid("serviceId"),
                new Tariff(e.uuid("tariffId"), e.text("serviceCode", 60), e.optionalText("serviceName", 200),
                        e.optionalUuid("facilityId"), payer, amount, currency, from, to));
    }

    private static LocalDate date(EventMessage e, String field) {
        try {
            return LocalDate.parse(e.text(field, 10));
        } catch (DateTimeParseException ex) {
            throw new InvalidEventException("The field " + field + " is not a date.", ex);
        }
    }
}
