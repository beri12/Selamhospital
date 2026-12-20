package health.selam.hms.clinical;

import static org.assertj.core.api.Assertions.assertThat;

import health.selam.hms.clinical.nursing.EarlyWarning;
import health.selam.hms.clinical.nursing.EarlyWarning.Risk;
import java.math.BigDecimal;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class EarlyWarningTest {

    @ParameterizedTest(name = "RR {0}, SpO2 {1}, O2 {2}, SBP {3}, HR {4}, {5}, T {6} -> {7} {8}")
    @CsvSource({
            "16, 98, false, 120, 72, ALERT, 36.8, 0, LOW",
            // Band edges: each one point.
            "11, 95, false, 110, 91, ALERT, 38.1, 5, MEDIUM",
            "21, 96, false, 120, 72, ALERT, 36.8, 2, LOW",
            // One parameter scoring three is low-medium, even with a low total.
            "16, 98, false, 120, 72, CONFUSION, 36.8, 3, LOW_MEDIUM",
            "8, 98, false, 120, 72, ALERT, 36.8, 3, LOW_MEDIUM",
            // Septic picture.
            "26, 91, true, 88, 132, VOICE, 39.4, 19, HIGH",
            "24, 93, false, 100, 111, ALERT, 36.0, 9, HIGH",
            "16, 98, true, 220, 40, ALERT, 35.0, 11, HIGH",
            "12, 96, false, 111, 51, ALERT, 36.1, 0, LOW",
            "20, 94, false, 219, 50, ALERT, 39.0, 3, LOW"
    })
    void scores(int rr, int spo2, boolean o2, int sbp, int hr, String avpu, String temp, int score, Risk risk) {
        EarlyWarning.Result r = EarlyWarning.score(rr, spo2, o2, sbp, hr, avpu, new BigDecimal(temp));
        assertThat(r.score()).isEqualTo(score);
        assertThat(r.risk()).isEqualTo(risk);
    }

    @Test
    @DisplayName("A partial set is incomplete, never scored as if the rest were normal")
    void partial() {
        EarlyWarning.Result r = EarlyWarning.score(30, 85, null, 80, 140, "UNRESPONSIVE", new BigDecimal("40"));
        assertThat(r.score()).isNull();
        assertThat(r.risk()).isEqualTo(Risk.INCOMPLETE);
    }
}
