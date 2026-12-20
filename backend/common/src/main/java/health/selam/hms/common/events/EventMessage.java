package health.selam.hms.common.events;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import health.selam.hms.common.outbox.OutboxPublisher;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;

/**
 * One message from another service's outbox, read strictly: anything missing
 * or malformed is an {@link InvalidEventException}, which the consumers send to
 * the dead letter topic rather than guess at.
 */
public final class EventMessage {

    private final String type;
    private final String version;
    private final Instant occurredAt;
    private final JsonNode payload;

    private EventMessage(String type, String version, Instant occurredAt, JsonNode payload) {
        this.type = type;
        this.version = version;
        this.occurredAt = occurredAt;
        this.payload = payload;
    }

    /** Reads the headers only; the payload is parsed by {@link #read}. Needs the type header. */
    public static String type(ConsumerRecord<String, String> message) {
        String type = header(message, OutboxPublisher.EVENT_TYPE);
        if (type == null) {
            throw new InvalidEventException("The message has no event type header.");
        }
        return type;
    }

    public static EventMessage read(ConsumerRecord<String, String> message, ObjectMapper mapper) {
        String type = type(message);
        String version = header(message, OutboxPublisher.EVENT_VERSION);
        String at = header(message, OutboxPublisher.OCCURRED_AT);
        if (at == null) {
            throw new InvalidEventException("The message has no occurred-at header.");
        }
        Instant occurredAt;
        try {
            occurredAt = Instant.parse(at);
        } catch (DateTimeParseException e) {
            throw new InvalidEventException("The occurred-at header is not a time.", e);
        }
        JsonNode node;
        try {
            node = message.value() == null ? null : mapper.readTree(message.value());
        } catch (Exception e) {
            throw new InvalidEventException("The payload is not JSON.", e);
        }
        if (node == null || !node.isObject()) {
            throw new InvalidEventException("The payload is not a JSON object.");
        }
        return new EventMessage(type, version, occurredAt, node);
    }

    public String type() { return type; }
    public String version() { return version; }
    public Instant occurredAt() { return occurredAt; }

    public void requireVersion(String expected, String why) {
        if (!expected.equals(version)) {
            throw new InvalidEventException(type + " version " + version + " " + why);
        }
    }

    public String text(String field, int max) {
        String v = optionalText(field, max);
        if (v == null) {
            throw new InvalidEventException("The field " + field + " is missing.");
        }
        return v;
    }

    public String optionalText(String field, int max) {
        JsonNode v = payload.get(field);
        if (v == null || v.isNull()) {
            return null;
        }
        if (!v.isTextual() || v.asText().isBlank()) {
            throw new InvalidEventException("The field " + field + " is not text.");
        }
        if (v.asText().length() > max) {
            throw new InvalidEventException("The field " + field + " is longer than " + max + " characters.");
        }
        return v.asText();
    }

    public UUID uuid(String field) {
        UUID v = optionalUuid(field);
        if (v == null) {
            throw new InvalidEventException("The field " + field + " is missing.");
        }
        return v;
    }

    public UUID optionalUuid(String field) {
        JsonNode v = payload.get(field);
        if (v == null || v.isNull()) {
            return null;
        }
        try {
            return UUID.fromString(v.asText());
        } catch (IllegalArgumentException e) {
            throw new InvalidEventException("The field " + field + " is not an identifier.", e);
        }
    }

    /** A time zone such as Africa/Addis_Ababa, or null when the field is absent. */
    public String optionalZone(String field) {
        String v = optionalText(field, 60);
        if (v == null) {
            return null;
        }
        try {
            return ZoneId.of(v).getId();
        } catch (DateTimeException e) {
            throw new InvalidEventException("The field " + field + " is not a time zone.", e);
        }
    }

    public List<String> textList(String field, int max) {
        JsonNode v = payload.get(field);
        if (v == null || !v.isArray()) {
            throw new InvalidEventException("The field " + field + " is not a list.");
        }
        List<String> out = new ArrayList<>();
        for (JsonNode item : v) {
            if (!item.isTextual() || item.asText().length() > max) {
                throw new InvalidEventException("The field " + field + " holds something that is not text.");
            }
            out.add(item.asText());
        }
        return out;
    }

    public boolean bool(String field) {
        JsonNode v = payload.get(field);
        if (v == null || !v.isBoolean()) {
            throw new InvalidEventException("The field " + field + " is not true or false.");
        }
        return v.booleanValue();
    }

    public long wholeNumber(String field) {
        JsonNode v = payload.get(field);
        if (v == null || !v.isIntegralNumber() || !v.canConvertToLong()) {
            throw new InvalidEventException("The field " + field + " is not a whole number.");
        }
        return v.longValue();
    }

    /** A decimal amount, written either as a JSON number or as text such as "12.50". */
    public BigDecimal decimal(String field) {
        JsonNode v = payload.get(field);
        if (v != null && v.isNumber()) {
            return v.decimalValue();
        }
        if (v != null && v.isTextual() && v.asText().length() <= 40) {
            try {
                return new BigDecimal(v.asText());
            } catch (NumberFormatException e) {
                throw new InvalidEventException("The field " + field + " is not a number.", e);
            }
        }
        throw new InvalidEventException("The field " + field + " is not a number.");
    }

    /** A list of JSON objects, such as the lines of a dispensing; the caller reads each one. */
    public List<JsonNode> objectList(String field) {
        JsonNode v = payload.get(field);
        if (v == null || !v.isArray()) {
            throw new InvalidEventException("The field " + field + " is not a list.");
        }
        List<JsonNode> out = new ArrayList<>();
        for (JsonNode item : v) {
            if (!item.isObject()) {
                throw new InvalidEventException("The field " + field + " holds something that is not an object.");
            }
            out.add(item);
        }
        return out;
    }

    public List<UUID> uuidList(String field) {
        List<UUID> out = new ArrayList<>();
        for (String s : textList(field, 36)) {
            try {
                out.add(UUID.fromString(s));
            } catch (IllegalArgumentException e) {
                throw new InvalidEventException("The field " + field + " holds something that is not an identifier.", e);
            }
        }
        return out;
    }

    private static String header(ConsumerRecord<String, String> message, String name) {
        Header h = message.headers().lastHeader(name);
        return h == null ? null : new String(h.value(), StandardCharsets.UTF_8);
    }
}
