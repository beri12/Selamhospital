package health.selam.hms.laboratory.analysers;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** What an analyser sent, whichever protocol it speaks. Values stay as text, exactly as sent. */
public record AnalyserMessage(String sender, String controlId, List<Specimen> specimens) {

    public enum Kind { PATIENT, QC, TEST }

    /** ids are every place the message may carry the barcode; patientIds is whatever it says about the patient. */
    public record Specimen(Kind kind, List<String> ids, List<String> patientIds, List<Reading> readings) {}

    /** analysedAt is the instrument's own clock, as it wrote it. */
    public record Reading(String code, String name, String value, String unit, String flags, String status,
                          boolean isFinal, String analysedAt) {}

    /** A message that can never be read, however often it is sent. */
    public static class Unreadable extends RuntimeException {
        public Unreadable(String message) {
            super(message);
        }
    }

    private static final Pattern STAMP = Pattern.compile("(\\d{12})(\\d{2})?(?:\\.\\d+)?([+-]\\d{4})?");

    /** UTF-8 when it is valid UTF-8, otherwise Latin-1, which older instruments send. */
    static String decode(byte[] raw) {
        try {
            return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(raw)).toString();
        } catch (CharacterCodingException e) {
            return new String(raw, StandardCharsets.ISO_8859_1);
        }
    }

    /** Trimmed, without control characters; null when nothing is left. */
    static String clean(String s) {
        if (s == null) {
            return null;
        }
        String t = s.replaceAll("\\p{Cntrl}", " ").strip();
        return t.isEmpty() ? null : t;
    }

    /** A unit is the first component, except that instruments write 10^9/L without escaping the caret. */
    static String unit(String field, char component) {
        String t = clean(field);
        if (t == null || t.startsWith("10" + component)) {
            return t;
        }
        int end = t.indexOf(component);
        return end < 0 ? t : clean(t.substring(0, end));
    }

    /** yyyyMMddHHmm[ss][+zzzz], in the hospital's time zone unless it names its own; null if it is anything else. */
    static java.time.Instant instant(String stamp, java.time.ZoneId zone) {
        Matcher m = STAMP.matcher(stamp == null ? "" : stamp.strip());
        if (!m.matches()) {
            return null;
        }
        try {
            java.time.LocalDateTime local = java.time.LocalDateTime.parse(
                    m.group(1) + (m.group(2) == null ? "00" : m.group(2)),
                    java.time.format.DateTimeFormatter.ofPattern("uuuuMMddHHmmss"));
            return local.atZone(m.group(3) == null ? zone : java.time.ZoneOffset.of(m.group(3))).toInstant();
        } catch (java.time.DateTimeException e) {
            return null;
        }
    }
}
