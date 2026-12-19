package health.selam.hms.clinical.domain;

import java.math.BigDecimal;
import java.util.Map;

/**
 * Adult reference bands used to flag a value at the point of entry. These are
 * display aids for a clinician, not a clinical decision, and paediatric and
 * obstetric bands are configured separately per department.
 */
public final class VitalSignRules {

    private record Band(BigDecimal low, BigDecimal high) {}

    private static final Map<String, Band> ADULT_BANDS = Map.of(
            "TEMPERATURE", new Band(new BigDecimal("36.0"), new BigDecimal("37.5")),
            "PULSE", new Band(new BigDecimal("60"), new BigDecimal("100")),
            "RESPIRATION", new Band(new BigDecimal("12"), new BigDecimal("20")),
            "SYSTOLIC_BP", new Band(new BigDecimal("90"), new BigDecimal("140")),
            "DIASTOLIC_BP", new Band(new BigDecimal("60"), new BigDecimal("90")),
            "OXYGEN_SATURATION", new Band(new BigDecimal("95"), new BigDecimal("100")));

    private VitalSignRules() {}

    /** Returns null when normal, L or H when outside the band, and LL or HH when far outside. */
    public static String flagFor(String type, BigDecimal value) {
        Band band = ADULT_BANDS.get(type);
        if (band == null || value == null) {
            return null;
        }
        if (value.compareTo(band.low()) < 0) {
            return value.compareTo(band.low().multiply(new BigDecimal("0.85"))) < 0 ? "LL" : "L";
        }
        if (value.compareTo(band.high()) > 0) {
            return value.compareTo(band.high().multiply(new BigDecimal("1.15"))) > 0 ? "HH" : "H";
        }
        return null;
    }

    /**
     * A simplified early warning score. A total of 7 or more triggers the
     * escalation shown on the nursing station board.
     */
    public static int earlyWarningScore(BigDecimal respiration, BigDecimal saturation,
                                        BigDecimal systolic, BigDecimal pulse, BigDecimal temperature) {
        int score = 0;
        score += bandScore(respiration, 12, 20, 9, 24);
        score += reverseBandScore(saturation, 96, 94, 92);
        score += bandScore(systolic, 111, 219, 101, 220);
        score += bandScore(pulse, 51, 90, 41, 110);
        score += bandScore(temperature, new BigDecimal("36.1"), new BigDecimal("38.0"),
                new BigDecimal("35.1"), new BigDecimal("39.1"));
        return score;
    }

    private static int bandScore(BigDecimal value, int normalLow, int normalHigh, int warnLow, int warnHigh) {
        return bandScore(value, BigDecimal.valueOf(normalLow), BigDecimal.valueOf(normalHigh),
                BigDecimal.valueOf(warnLow), BigDecimal.valueOf(warnHigh));
    }

    private static int bandScore(BigDecimal value, BigDecimal normalLow, BigDecimal normalHigh,
                                 BigDecimal warnLow, BigDecimal warnHigh) {
        if (value == null) {
            return 0;
        }
        if (value.compareTo(normalLow) >= 0 && value.compareTo(normalHigh) <= 0) {
            return 0;
        }
        if (value.compareTo(warnLow) < 0 || value.compareTo(warnHigh) > 0) {
            return 3;
        }
        return 1;
    }

    private static int reverseBandScore(BigDecimal value, int normal, int warn, int severe) {
        if (value == null) {
            return 0;
        }
        if (value.compareTo(BigDecimal.valueOf(normal)) >= 0) {
            return 0;
        }
        if (value.compareTo(BigDecimal.valueOf(severe)) < 0) {
            return 3;
        }
        return value.compareTo(BigDecimal.valueOf(warn)) < 0 ? 2 : 1;
    }
}
