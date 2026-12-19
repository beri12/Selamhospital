package health.selam.hms.clinical;

import static org.assertj.core.api.Assertions.assertThat;

import health.selam.hms.clinical.domain.VitalSignRules;
import java.math.BigDecimal;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class VitalSignRulesTest {

    @Test
    @DisplayName("A value inside the adult band carries no flag")
    void normalValueIsNotFlagged() {
        assertThat(VitalSignRules.flagFor("TEMPERATURE", new BigDecimal("36.8"))).isNull();
        assertThat(VitalSignRules.flagFor("PULSE", new BigDecimal("72"))).isNull();
    }

    @Test
    @DisplayName("A value outside the band is flagged, and far outside is flagged twice")
    void abnormalValuesAreFlagged() {
        assertThat(VitalSignRules.flagFor("TEMPERATURE", new BigDecimal("38.4"))).isEqualTo("H");
        assertThat(VitalSignRules.flagFor("OXYGEN_SATURATION", new BigDecimal("78"))).isEqualTo("LL");
    }

    @Test
    @DisplayName("An unknown measurement type is never flagged rather than guessed")
    void unknownTypeIsNotFlagged() {
        assertThat(VitalSignRules.flagFor("PEAK_FLOW", new BigDecimal("300"))).isNull();
    }

    @Test
    @DisplayName("The deteriorating patient on the ward board scores high enough to escalate")
    void earlyWarningScoreEscalates() {
        int score = VitalSignRules.earlyWarningScore(
                new BigDecimal("26"), new BigDecimal("91"), new BigDecimal("104"),
                new BigDecimal("118"), new BigDecimal("38.6"));
        assertThat(score).isGreaterThanOrEqualTo(7);
    }

    @Test
    @DisplayName("A well patient scores zero")
    void wellPatientScoresZero() {
        int score = VitalSignRules.earlyWarningScore(
                new BigDecimal("16"), new BigDecimal("98"), new BigDecimal("120"),
                new BigDecimal("72"), new BigDecimal("36.7"));
        assertThat(score).isZero();
    }
}
