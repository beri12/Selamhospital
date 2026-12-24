package health.selam.hms.patient.domain;

import java.security.SecureRandom;
import java.util.Locale;
import java.util.Optional;
import java.util.random.RandomGenerator;

/**
 * The identifier printed on the patient card and encoded in both of its
 * barcodes: {@code SLM-XXXX-XXXX-C}.
 *
 * The eight middle characters are random, drawn from Crockford's base 32
 * alphabet (no I, L, O or U, so they cannot be confused with 1 and 0), which
 * gives about a trillion values. Registration checks the value is unused before
 * keeping it. The last character, from the same alphabet, is a Damm check
 * character: the check runs over the totally anti-symmetric quasigroup
 * {@code x * y = 2x + y} in the field GF(32). A single misread or mistyped
 * character, or two adjacent characters swapped, makes the identifier invalid,
 * so a scan or a typed value is refused instead of opening someone else's
 * record. (MOD 37,36 was tried first and missed some adjacent swaps.)
 *
 * Identifiers issued before this format, {@code SLM-} and eight hexadecimal
 * characters, carry no check character. They remain valid, because they are
 * already printed on cards.
 */
public final class MasterIdentifier {

    static final String ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ";
    private static final RandomGenerator RANDOM = new SecureRandom();

    private MasterIdentifier() {}

    /** What a value typed or scanned at a desk turns out to be. */
    public enum Kind { CURRENT, LEGACY, NOT_MASTER, INVALID }

    public static String generate() {
        return generate(RANDOM);
    }

    static String generate(RandomGenerator random) {
        StringBuilder payload = new StringBuilder(8);
        for (int i = 0; i < 8; i++) {
            payload.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
        }
        return format(payload.toString());
    }

    static String format(String payload) {
        return "SLM-" + payload.substring(0, 4) + "-" + payload.substring(4) + "-" + checkCharacter(payload);
    }

    /** The character c for which the Damm interim over payload then c is zero: since x * c = 2x + c, c = 2x. */
    static char checkCharacter(String payload) {
        return ALPHABET.charAt(times2(interim(payload)));
    }

    static boolean checks(String payloadWithCheck) {
        return interim(payloadWithCheck) == 0;
    }

    private static int interim(String s) {
        int x = 0;
        for (int i = 0; i < s.length(); i++) {
            int v = ALPHABET.indexOf(s.charAt(i));
            if (v < 0) {
                return -1;
            }
            x = times2(x) ^ v; // addition in GF(32) is exclusive or
        }
        return x;
    }

    /** Multiplication by the element x in GF(32), reduced by the primitive polynomial x^5 + x^2 + 1. */
    private static int times2(int a) {
        int r = a << 1;
        return (r & 0x20) != 0 ? (r ^ 0x25) & 0x1F : r;
    }

    /** Upper case, without surrounding spaces. Nothing else is changed: a corrected value would be a guess. */
    public static String normalise(String raw) {
        return raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT);
    }

    public static Kind classify(String raw) {
        String v = normalise(raw);
        if (!v.startsWith("SLM-")) {
            return Kind.NOT_MASTER;
        }
        if (v.matches("SLM-[0-9A-F]{8}")) {
            return Kind.LEGACY;
        }
        if (v.matches("SLM-[0-9A-Z]{4}-[0-9A-Z]{4}-[0-9A-Z]")) {
            String payload = v.substring(4, 8) + v.substring(9, 13);
            return checks(payload + v.charAt(14)) ? Kind.CURRENT : Kind.INVALID;
        }
        return Kind.INVALID;
    }

    public static Optional<String> valid(String raw) {
        Kind kind = classify(raw);
        return kind == Kind.CURRENT || kind == Kind.LEGACY ? Optional.of(normalise(raw)) : Optional.empty();
    }
}
