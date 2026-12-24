package health.selam.hms.clinical.triage;

import java.math.BigDecimal;

/**
 * The vital signs taken at triage, each with the one unit it is recorded in
 * and the range a measurement can physically fall in. The range catches a
 * typing slip (a temperature of 375); it says nothing about what is normal.
 */
public enum VitalKind {
    TEMPERATURE("°C", "25", "45"),
    PULSE("/min", "20", "250"),
    RESPIRATION("/min", "4", "80"),
    SYSTOLIC_BP("mmHg", "40", "300"),
    DIASTOLIC_BP("mmHg", "20", "200"),
    OXYGEN_SATURATION("%", "50", "100"),
    WEIGHT("kg", "0.3", "400"),
    HEIGHT("cm", "20", "250");

    private final String unit;
    private final BigDecimal lowest;
    private final BigDecimal highest;

    VitalKind(String unit, String lowest, String highest) {
        this.unit = unit;
        this.lowest = new BigDecimal(lowest);
        this.highest = new BigDecimal(highest);
    }

    public String unit() { return unit; }

    public boolean plausible(BigDecimal value) {
        return value.compareTo(lowest) >= 0 && value.compareTo(highest) <= 0;
    }

    public String range() {
        return lowest.toPlainString() + " to " + highest.toPlainString() + " " + unit;
    }
}
