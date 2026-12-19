package health.selam.hms.laboratory.domain;

import java.math.BigDecimal;
import java.util.Map;

/**
 * Reference and panic limits. The panic list is short on purpose. These are the
 * values that make someone pick up a telephone.
 */
public final class ReferenceRanges {

    private record Panic(BigDecimal low, BigDecimal high) {}

    private static final Map<String, Panic> PANIC_LIMITS = Map.of(
            "K", new Panic(new BigDecimal("2.5"), new BigDecimal("6.5")),
            "NA", new Panic(new BigDecimal("120"), new BigDecimal("160")),
            "GLU", new Panic(new BigDecimal("2.2"), new BigDecimal("25.0")),
            "HB", new Panic(new BigDecimal("7.0"), new BigDecimal("20.0")),
            "PLT", new Panic(new BigDecimal("50"), new BigDecimal("1000")),
            "CA", new Panic(new BigDecimal("1.6"), new BigDecimal("3.5")));

    private ReferenceRanges() {}

    /** NORMAL, LOW, HIGH, PANIC_LOW or PANIC_HIGH. Null for a result with no numeric value. */
    public static String flag(String analyteCode, BigDecimal value, BigDecimal low, BigDecimal high) {
        if (value == null) {
            return null;
        }
        Panic panic = PANIC_LIMITS.get(analyteCode == null ? "" : analyteCode.toUpperCase());
        if (panic != null) {
            if (value.compareTo(panic.low()) <= 0) {
                return "PANIC_LOW";
            }
            if (value.compareTo(panic.high()) >= 0) {
                return "PANIC_HIGH";
            }
        }
        if (low != null && value.compareTo(low) < 0) {
            return "LOW";
        }
        if (high != null && value.compareTo(high) > 0) {
            return "HIGH";
        }
        return "NORMAL";
    }

    /**
     * A delta check compares a result with the previous one for the same
     * analyte. A large unexplained swing usually means the wrong tube.
     */
    public static boolean failsDeltaCheck(BigDecimal previous, BigDecimal current, BigDecimal allowedPercent) {
        if (previous == null || current == null || previous.signum() == 0) {
            return false;
        }
        BigDecimal change = current.subtract(previous).abs()
                .divide(previous.abs(), 4, java.math.RoundingMode.HALF_UP)
                .multiply(BigDecimal.valueOf(100));
        return change.compareTo(allowedPercent) > 0;
    }

    private static final Map<String, BigDecimal[]> ADULT_REFERENCE = Map.of(
            "K", new BigDecimal[]{new BigDecimal("3.5"), new BigDecimal("5.1")},
            "NA", new BigDecimal[]{new BigDecimal("135"), new BigDecimal("145")},
            "UREA", new BigDecimal[]{new BigDecimal("2.5"), new BigDecimal("7.1")},
            "CREAT", new BigDecimal[]{new BigDecimal("45"), new BigDecimal("84")},
            "HB", new BigDecimal[]{new BigDecimal("12.0"), new BigDecimal("15.5")},
            "WBC", new BigDecimal[]{new BigDecimal("4.0"), new BigDecimal("11.0")});

    public static BigDecimal[] adultReferenceFor(String analyteCode) {
        return ADULT_REFERENCE.get(analyteCode == null ? "" : analyteCode.toUpperCase());
    }
}
