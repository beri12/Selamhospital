package health.selam.hms.patient;

import static org.assertj.core.api.Assertions.assertThat;

import health.selam.hms.patient.service.DuplicateDetectionService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class DuplicateDetectionServiceTest {

    @Test
    @DisplayName("Ethiopian numbers written with and without the country code compare as the same number")
    void normalisesPhoneNumbers() {
        String withCode = DuplicateDetectionService.normalisePhone("+251 91 234 5678");
        String withoutCode = DuplicateDetectionService.normalisePhone("0912345678");
        assertThat(withCode).isEqualTo(withoutCode);
    }

    @Test
    @DisplayName("A blank phone number normalises to null rather than an empty string")
    void blankPhoneIsNull() {
        assertThat(DuplicateDetectionService.normalisePhone("   ")).isNull();
        assertThat(DuplicateDetectionService.normalisePhone(null)).isNull();
    }
}
