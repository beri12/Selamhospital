package health.selam.hms.radiology;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class RadiologyRulesTest {

    @Test
    @DisplayName("Accession numbers: facility code, year, six digits, never over DICOM's 16 characters")
    void accession() {
        assertThat(RadiologyRules.accession("BOLE", 2026, 123)).isEqualTo("BOLE26000123");
        assertThat(RadiologyRules.accession("bole-main", 2027, 1)).isEqualTo("BOLEMA27000001");
        assertThat(RadiologyRules.accession("ADDIS-ABABA-CENTRAL", 2099, 999_999))
                .isEqualTo("ADDISA99999999").hasSizeLessThanOrEqualTo(RadiologyRules.ACCESSION_MAX);
        assertThatThrownBy(() -> RadiologyRules.accession("BOLE", 2026, 1_000_000))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> RadiologyRules.accession("--", 2026, 1)).isInstanceOf(IllegalArgumentException.class);
    }
}
