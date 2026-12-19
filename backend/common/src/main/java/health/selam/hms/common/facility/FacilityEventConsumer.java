package health.selam.hms.common.facility;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import health.selam.hms.common.outbox.OutboxPublisher;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Keeps facility_reference in step with the organisation service.
 *
 * Off unless the service sets {@code selam.facilities.reference=true}. A
 * service that turns it on owns a facility_reference table in its own schema
 * (see the patient service's V4 migration) and consumes selam.facility from
 * the beginning, which is compacted so the latest state of every facility is
 * always there to read.
 *
 * FacilityRegistered (version 1) and FacilityChanged (version 2) both carry the
 * facility's whole state. An event type this service does not use is skipped.
 * A message that claims to be one of these but cannot be read is refused to the
 * dead letter topic. FacilityChanged version 1 lacked the code; it is refused
 * the same way rather than guessed at.
 */
@Component
@ConditionalOnProperty(prefix = "selam.facilities", name = "reference", havingValue = "true")
public class FacilityEventConsumer {

    private static final Logger log = LoggerFactory.getLogger(FacilityEventConsumer.class);

    private final FacilityReferences references;
    private final ObjectMapper mapper;

    public FacilityEventConsumer(FacilityReferences references, ObjectMapper mapper) {
        this.references = references;
        this.mapper = mapper;
    }

    @KafkaListener(id = "${spring.application.name}-facility-reference",
            topics = "${selam.facilities.topic:selam.facility}",
            groupId = "${spring.kafka.consumer.group-id:${spring.application.name}}")
    public void onMessage(ConsumerRecord<String, String> message) {
        String type = header(message, OutboxPublisher.EVENT_TYPE);
        if (type == null) {
            throw new InvalidEventException("The message has no event type header.");
        }
        if (!type.equals("FacilityRegistered") && !type.equals("FacilityChanged")) {
            log.debug("Facility event {} is not used here", type);
            return;
        }
        String version = header(message, OutboxPublisher.EVENT_VERSION);
        if (type.equals("FacilityChanged") && !"2".equals(version)) {
            throw new InvalidEventException("FacilityChanged version " + version + " does not carry the facility code.");
        }
        Instant occurredAt = occurredAt(header(message, OutboxPublisher.OCCURRED_AT));
        JsonNode p = parse(message.value());
        FacilityReference facility = new FacilityReference(
                uuid(p, "facilityId", true), uuid(p, "organizationId", true), uuid(p, "parentId", false),
                text(p, "code", 40), text(p, "name", 160), text(p, "type", 40),
                type.equals("FacilityRegistered") ? "ACTIVE" : text(p, "status", 20));
        if (!references.apply(facility, occurredAt)) {
            log.info("Facility {} event from {} is older than the state held; kept the newer state",
                    facility.facilityId(), occurredAt);
        }
    }

    private JsonNode parse(String value) {
        try {
            JsonNode node = value == null ? null : mapper.readTree(value);
            if (node == null || !node.isObject()) {
                throw new InvalidEventException("The payload is not a JSON object.");
            }
            return node;
        } catch (InvalidEventException e) {
            throw e;
        } catch (Exception e) {
            throw new InvalidEventException("The payload is not JSON.", e);
        }
    }

    private static String header(ConsumerRecord<String, String> message, String name) {
        Header h = message.headers().lastHeader(name);
        return h == null ? null : new String(h.value(), StandardCharsets.UTF_8);
    }

    private static Instant occurredAt(String raw) {
        if (raw == null) {
            throw new InvalidEventException("The message has no occurred-at header.");
        }
        try {
            return Instant.parse(raw);
        } catch (DateTimeParseException e) {
            throw new InvalidEventException("The occurred-at header is not a time.", e);
        }
    }

    private static String text(JsonNode p, String field, int max) {
        JsonNode v = p.get(field);
        if (v == null || !v.isTextual() || v.asText().isBlank()) {
            throw new InvalidEventException("The field " + field + " is missing.");
        }
        if (v.asText().length() > max) {
            throw new InvalidEventException("The field " + field + " is longer than " + max + " characters.");
        }
        return v.asText();
    }

    private static UUID uuid(JsonNode p, String field, boolean required) {
        JsonNode v = p.get(field);
        if (v == null || v.isNull()) {
            if (required) {
                throw new InvalidEventException("The field " + field + " is missing.");
            }
            return null;
        }
        try {
            return UUID.fromString(v.asText());
        } catch (IllegalArgumentException e) {
            throw new InvalidEventException("The field " + field + " is not an identifier.", e);
        }
    }
}
