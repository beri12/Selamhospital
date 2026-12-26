package health.selam.hms.laboratory.analysers;

import health.selam.hms.laboratory.catalogue.CatalogueDtos.AnalyteView;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.regex.Pattern;

/**
 * Whether what an analyser sent can stand as a result. Nothing is guessed: no
 * unit is converted and no "greater than" is turned into a number. What cannot
 * be used says why, and a technician decides.
 */
final class AnalyserRules {

    private static final Pattern NUMBER = Pattern.compile("[+-]?\\d+(\\.\\d+)?");
    private static final BigDecimal LARGEST = new BigDecimal("9999999999.9999");

    /** One of number and text, or a problem. */
    record Usable(BigDecimal number, String text, String problem) {
        static Usable not(String why) {
            return new Usable(null, null, why);
        }
    }

    /** mappedUnit is how this analyser writes the unit, when not as the catalogue does. */
    static Usable check(String value, String unit, boolean isFinal, AnalyteView a, String mappedUnit) {
        if (!isFinal) {
            return Usable.not("The analyser marked this value as not final.");
        }
        if (value == null) {
            return Usable.not("The analyser sent no value.");
        }
        if (a.resultType().equals("TEXT")) {
            return new Usable(null, value, null);
        }
        if (!NUMBER.matcher(value).matches()) {
            return Usable.not("The analyser sent \"" + value + "\", which is not a plain number.");
        }
        String expected = mappedUnit == null ? a.unit() : mappedUnit;
        if (expected == null ? unit != null : !expected.equals(unit)) {
            return Usable.not((unit == null ? "The analyser sent no unit" : "The analyser sent the unit " + unit)
                    + (expected == null ? ", and none is expected." : "; " + expected + " is expected."));
        }
        int decimals = a.decimals() == null ? 4 : a.decimals();
        BigDecimal number = new BigDecimal(value).setScale(decimals, RoundingMode.HALF_UP);
        if (number.abs().compareTo(LARGEST) > 0) {
            return Usable.not("The value is larger than the laboratory can record.");
        }
        return new Usable(number, null, null);
    }

    private AnalyserRules() {}
}
