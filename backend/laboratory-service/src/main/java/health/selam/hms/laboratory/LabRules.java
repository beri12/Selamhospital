package health.selam.hms.laboratory;

import java.math.BigDecimal;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * The rules that turn a number into a flag. The ranges come from the
 * laboratory's own catalogue; none are built in.
 */
public final class LabRules {

    /** One reference range as the laboratory set it. Any bound may be missing. */
    public record Range(String sex, Integer ageFromYears, Integer ageToYears, BigDecimal low, BigDecimal high,
                        BigDecimal criticalLow, BigDecimal criticalHigh) {

        boolean fits(String patientSex, Integer ageYears) {
            if (sex != null && !sex.equals(patientSex)) {
                return false;
            }
            if (ageFromYears != null || ageToYears != null) {
                if (ageYears == null) {
                    return false;
                }
                if (ageFromYears != null && ageYears < ageFromYears) {
                    return false;
                }
                if (ageToYears != null && ageYears >= ageToYears) {
                    return false;
                }
            }
            return true;
        }

        int width() {
            int from = ageFromYears == null ? 0 : ageFromYears;
            int to = ageToYears == null ? 1000 : ageToYears;
            return to - from;
        }

        /** How the range reads to a person: "Female, 18 years and over". */
        public String label() {
            String who = sex == null ? "All" : sex.equals("FEMALE") ? "Female" : "Male";
            if (ageFromYears == null && ageToYears == null) {
                return who;
            }
            if (ageToYears == null) {
                return who + ", " + ageFromYears + " years and over";
            }
            return who + ", " + (ageFromYears == null ? 0 : ageFromYears) + " to under " + ageToYears + " years";
        }
    }

    /**
     * The range for this patient: one written for their sex before one for
     * anyone, then the narrowest age band. A patient of unknown age only gets
     * a range that does not depend on age.
     */
    public static Optional<Range> rangeFor(List<Range> ranges, String sex, Integer ageYears) {
        return ranges.stream()
                .filter(r -> r.fits(sex, ageYears))
                .min(Comparator.<Range>comparingInt(r -> r.sex() == null ? 1 : 0).thenComparingInt(Range::width));
    }

    /** NORMAL, LOW, HIGH, PANIC_LOW or PANIC_HIGH; null when there is no range to compare with. */
    public static String flag(BigDecimal value, Range range) {
        if (value == null || range == null) {
            return null;
        }
        if (range.criticalLow() != null && value.compareTo(range.criticalLow()) <= 0) {
            return "PANIC_LOW";
        }
        if (range.criticalHigh() != null && value.compareTo(range.criticalHigh()) >= 0) {
            return "PANIC_HIGH";
        }
        if (range.low() != null && value.compareTo(range.low()) < 0) {
            return "LOW";
        }
        if (range.high() != null && value.compareTo(range.high()) > 0) {
            return "HIGH";
        }
        if (range.low() == null && range.high() == null) {
            return null;
        }
        return "NORMAL";
    }

    public static boolean critical(String flag) {
        return "PANIC_LOW".equals(flag) || "PANIC_HIGH".equals(flag);
    }

    /** Two ranges for the same sex whose ages overlap would make the choice ambiguous. */
    public static boolean overlap(Range a, Range b) {
        if (a.sex() == null ? b.sex() != null : !a.sex().equals(b.sex())) {
            return false;
        }
        int aFrom = a.ageFromYears() == null ? 0 : a.ageFromYears();
        int aTo = a.ageToYears() == null ? Integer.MAX_VALUE : a.ageToYears();
        int bFrom = b.ageFromYears() == null ? 0 : b.ageFromYears();
        int bTo = b.ageToYears() == null ? Integer.MAX_VALUE : b.ageToYears();
        return aFrom < bTo && bFrom < aTo;
    }

    /**
     * A specimen barcode: the facility code, the date, a four digit sequence
     * for the day and a check digit. The check digit catches a number keyed
     * in by hand when the scanner fails.
     */
    public static String barcode(String facilityCode, String yymmdd, int sequence) {
        String body = facilityCode.toUpperCase().replaceAll("[^A-Z0-9]", "") + yymmdd + "%04d".formatted(sequence);
        return body + checkDigit(body);
    }

    /** Modulo 10, doubling every second character from the right; letters count by their place in the alphabet. */
    public static int checkDigit(String body) {
        int sum = 0;
        boolean doubling = true;
        for (int i = body.length() - 1; i >= 0; i--) {
            char c = body.charAt(i);
            int value = Character.isDigit(c) ? c - '0' : (c - 'A' + 10) % 10;
            if (doubling) {
                value *= 2;
                if (value > 9) {
                    value -= 9;
                }
            }
            sum += value;
            doubling = !doubling;
        }
        return (10 - (sum % 10)) % 10;
    }

    public static boolean barcodeValid(String barcode) {
        if (barcode == null || barcode.length() < 2 || !barcode.matches("[A-Z0-9]+")) {
            return false;
        }
        char last = barcode.charAt(barcode.length() - 1);
        return Character.isDigit(last) && checkDigit(barcode.substring(0, barcode.length() - 1)) == last - '0';
    }

    private LabRules() {}

    /** Whether a LOINC code's check digit (mod 10) is right, as in 718-7. */
    public static boolean loinc(String code) {
        if (!code.matches("[0-9]{1,7}-[0-9]")) {
            return false;
        }
        int sum = 0;
        boolean twice = true;
        for (int i = code.length() - 3; i >= 0; i--) {
            int digit = code.charAt(i) - '0';
            int value = twice ? digit * 2 : digit;
            sum += value > 9 ? value - 9 : value;
            twice = !twice;
        }
        return (10 - sum % 10) % 10 == code.charAt(code.length() - 1) - '0';
    }
}
