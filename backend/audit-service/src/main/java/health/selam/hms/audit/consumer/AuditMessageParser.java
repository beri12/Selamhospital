package health.selam.hms.audit.consumer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import health.selam.hms.audit.store.AuditRecord;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Reads an audit message as the shared library writes it, and checks it
 * against what the table can hold. A message that does not fit is refused as a
 * whole rather than shortened, because a trimmed audit row is a false one.
 */
@Component
public class AuditMessageParser {

    static final Set<String> OUTCOMES = Set.of("SUCCEEDED", "DENIED", "FAILED");

    private final ObjectMapper mapper;

    public AuditMessageParser(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    public AuditRecord parse(String value) {
        if (value == null || value.isBlank()) {
            throw new InvalidAuditMessage("The message is empty.");
        }
        JsonNode node;
        try {
            node = mapper.readTree(value);
        } catch (Exception e) {
            throw new InvalidAuditMessage("The message is not JSON.", e);
        }
        if (node == null || !node.isObject()) {
            throw new InvalidAuditMessage("The message is not a JSON object.");
        }
        String outcome = text(node, "outcome", 20, false);
        if (outcome != null && !OUTCOMES.contains(outcome)) {
            throw new InvalidAuditMessage("Unknown outcome " + outcome + ".");
        }
        return new AuditRecord(
                uuid(node, "id", true),
                uuid(node, "userId", false),
                uuid(node, "organizationId", true),
                uuid(node, "facilityId", false),
                text(node, "action", 80, true),
                text(node, "resourceType", 80, true),
                text(node, "resourceId", 120, false),
                text(node, "purpose", 60, false),
                node.path("breakGlass").asBoolean(false),
                text(node, "sourceApplication", 80, false),
                text(node, "correlationId", 64, false),
                json(node, "beforeValue"),
                json(node, "afterValue"),
                instant(node, "occurredAt"),
                outcome,
                null);
    }

    private static String text(JsonNode node, String field, int max, boolean required) {
        JsonNode v = node.get(field);
        if (v == null || v.isNull()) {
            if (required) {
                throw new InvalidAuditMessage("The field " + field + " is missing.");
            }
            return null;
        }
        if (!v.isTextual()) {
            throw new InvalidAuditMessage("The field " + field + " is not text.");
        }
        String s = v.asText();
        if (required && s.isBlank()) {
            throw new InvalidAuditMessage("The field " + field + " is empty.");
        }
        if (s.length() > max) {
            throw new InvalidAuditMessage("The field " + field + " is longer than " + max + " characters.");
        }
        return s;
    }

    private static UUID uuid(JsonNode node, String field, boolean required) {
        String s = text(node, field, 36, required);
        if (s == null) {
            return null;
        }
        try {
            return UUID.fromString(s);
        } catch (IllegalArgumentException e) {
            throw new InvalidAuditMessage("The field " + field + " is not an identifier.", e);
        }
    }

    /** Jackson writes an Instant either as ISO text or, by default, as decimal epoch seconds. */
    private static Instant instant(JsonNode node, String field) {
        JsonNode v = node.get(field);
        if (v == null || v.isNull()) {
            throw new InvalidAuditMessage("The field " + field + " is missing.");
        }
        try {
            if (v.isNumber()) {
                java.math.BigDecimal seconds = v.decimalValue();
                long whole = seconds.longValue();
                int nanos = seconds.subtract(java.math.BigDecimal.valueOf(whole)).movePointRight(9).intValue();
                return Instant.ofEpochSecond(whole, nanos);
            }
            return Instant.parse(v.asText());
        } catch (DateTimeParseException | ArithmeticException e) {
            throw new InvalidAuditMessage("The field " + field + " is not a time.", e);
        }
    }

    /** before and after hold JSON text written by the sender. It must parse, or the jsonb insert would fail. */
    private String json(JsonNode node, String field) {
        JsonNode v = node.get(field);
        if (v == null || v.isNull()) {
            return null;
        }
        if (!v.isTextual()) {
            return v.toString();
        }
        try {
            mapper.readTree(v.asText());
            return v.asText();
        } catch (Exception e) {
            throw new InvalidAuditMessage("The field " + field + " is not JSON.", e);
        }
    }
}
