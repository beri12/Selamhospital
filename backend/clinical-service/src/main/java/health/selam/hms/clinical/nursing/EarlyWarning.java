package health.selam.hms.clinical.nursing;

import java.math.BigDecimal;

/**
 * The early warning score for an adult observation set, with the published
 * NEWS2 parameter bands and its oxygen saturation scale 1. Scale 2, for
 * patients with hypercapnic respiratory failure whose target saturation is
 * lower, is not built: such a patient scores too high here, and the nurse's
 * judgement decides. The score supports escalation; it decides nothing, and
 * the facility must confirm it before clinical use (docs/nursing.md).
 *
 * A score needs all seven parameters. A partial set is recorded as
 * incomplete rather than scored as if the missing values were normal.
 */
public final class EarlyWarning {

    public enum Risk { LOW, LOW_MEDIUM, MEDIUM, HIGH, INCOMPLETE }

    public record Result(Integer score, Risk risk) {}

    private EarlyWarning() {}

    public static Result score(Integer respiratoryRate, Integer saturation, Boolean onOxygen, Integer systolic,
                               Integer heartRate, String consciousness, BigDecimal temperature) {
        if (respiratoryRate == null || saturation == null || onOxygen == null || systolic == null
                || heartRate == null || consciousness == null || temperature == null) {
            return new Result(null, Risk.INCOMPLETE);
        }
        int[] parts = {
                respiration(respiratoryRate), saturation(saturation), onOxygen ? 2 : 0, systolic(systolic),
                pulse(heartRate), "ALERT".equals(consciousness) ? 0 : 3, temperature(temperature)
        };
        int total = 0;
        boolean redScore = false;
        for (int part : parts) {
            total += part;
            redScore |= part == 3;
        }
        Risk risk = total >= 7 ? Risk.HIGH : total >= 5 ? Risk.MEDIUM : redScore ? Risk.LOW_MEDIUM : Risk.LOW;
        return new Result(total, risk);
    }

    static int respiration(int v) {
        if (v <= 8) return 3;
        if (v <= 11) return 1;
        if (v <= 20) return 0;
        if (v <= 24) return 2;
        return 3;
    }

    static int saturation(int v) {
        if (v <= 91) return 3;
        if (v <= 93) return 2;
        if (v <= 95) return 1;
        return 0;
    }

    static int systolic(int v) {
        if (v <= 90) return 3;
        if (v <= 100) return 2;
        if (v <= 110) return 1;
        if (v <= 219) return 0;
        return 3;
    }

    static int pulse(int v) {
        if (v <= 40) return 3;
        if (v <= 50) return 1;
        if (v <= 90) return 0;
        if (v <= 110) return 1;
        if (v <= 130) return 2;
        return 3;
    }

    static int temperature(BigDecimal v) {
        if (v.compareTo(new BigDecimal("35.0")) <= 0) return 3;
        if (v.compareTo(new BigDecimal("36.0")) <= 0) return 1;
        if (v.compareTo(new BigDecimal("38.0")) <= 0) return 0;
        if (v.compareTo(new BigDecimal("39.0")) <= 0) return 1;
        return 2;
    }
}
