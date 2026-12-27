package health.selam.hms.laboratory;

import static org.assertj.core.api.Assertions.assertThat;

import health.selam.hms.laboratory.LabRules.Range;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class LabRulesTest {

    static BigDecimal d(String v) { return new BigDecimal(v); }

    // Example ranges written for the test, not clinical advice.
    final Range anyone = new Range(null, null, null, d("120"), d("160"), d("70"), d("200"));
    final Range women = new Range("FEMALE", 18, null, d("120"), d("155"), d("70"), d("200"));
    final Range men = new Range("MALE", 18, null, d("130"), d("170"), d("70"), d("200"));
    final Range children = new Range(null, 1, 12, d("110"), d("140"), d("60"), d("190"));

    @Test
    @DisplayName("The range for the patient's sex wins over one for anyone, then the narrowest age band")
    void choosesRange() {
        List<Range> ranges = List.of(anyone, women, men, children);
        assertThat(LabRules.rangeFor(ranges, "FEMALE", 30)).contains(women);
        assertThat(LabRules.rangeFor(ranges, "MALE", 30)).contains(men);
        assertThat(LabRules.rangeFor(ranges, "MALE", 8)).contains(children);
        assertThat(LabRules.rangeFor(ranges, "UNKNOWN", 30)).contains(anyone);
        assertThat(LabRules.rangeFor(ranges, "FEMALE", null)).as("age unknown: only an age-free range").contains(anyone);
        assertThat(LabRules.rangeFor(List.of(women), "MALE", 30)).isEmpty();
    }

    @Test
    @DisplayName("Critical limits come before the reference range; no range means no flag")
    void flags() {
        assertThat(LabRules.flag(d("65"), women)).isEqualTo("PANIC_LOW");
        assertThat(LabRules.flag(d("70"), women)).as("at the limit is critical").isEqualTo("PANIC_LOW");
        assertThat(LabRules.flag(d("119"), women)).isEqualTo("LOW");
        assertThat(LabRules.flag(d("140"), women)).isEqualTo("NORMAL");
        assertThat(LabRules.flag(d("156"), women)).isEqualTo("HIGH");
        assertThat(LabRules.flag(d("200"), women)).isEqualTo("PANIC_HIGH");
        assertThat(LabRules.flag(d("140"), null)).isNull();
        assertThat(LabRules.flag(d("140"), new Range(null, null, null, null, null, d("50"), null))).isNull();
        assertThat(women.label()).isEqualTo("Female, 18 years and over");
        assertThat(children.label()).isEqualTo("All, 1 to under 12 years");
    }

    @Test
    @DisplayName("Overlapping ages for the same sex are ambiguous; different sexes are not")
    void overlaps() {
        assertThat(LabRules.overlap(anyone, children)).isTrue();
        assertThat(LabRules.overlap(women, men)).isFalse();
        assertThat(LabRules.overlap(children, new Range(null, 12, 18, null, null, null, null))).isFalse();
    }

    @Test
    @DisplayName("A barcode carries the facility, the day and a check digit that catches a mistyped number")
    void barcodes() {
        String code = LabRules.barcode("BOLE", "270104", 7);
        assertThat(code).startsWith("BOLE2701040007").hasSize(15);
        assertThat(LabRules.barcodeValid(code)).isTrue();
        String mistyped = code.substring(0, 12) + "70" + code.charAt(14);
        assertThat(LabRules.barcodeValid(mistyped)).as("two digits swapped").isFalse();
        assertThat(LabRules.barcodeValid("bole2701040007" + code.charAt(14))).isFalse();
    }

    @Test
    @DisplayName("A LOINC code is accepted only with the right check digit")
    void loinc() {
        assertThat(LabRules.loinc("718-7")).isTrue();
        assertThat(LabRules.loinc("2345-7")).isTrue();
        assertThat(LabRules.loinc("178-7")).isFalse();
        assertThat(LabRules.loinc("718")).isFalse();
    }
}
