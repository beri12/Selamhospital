package health.selam.hms.laboratory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import health.selam.hms.laboratory.domain.LabResult;
import health.selam.hms.laboratory.domain.ReferenceRanges;
import health.selam.hms.laboratory.service.BarcodeGenerator;
import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class LaboratoryRulesTest {

    @Test
    @DisplayName("A potassium of 6.8 is a panic value, not merely high")
    void panicPotassium() {
        String flag = ReferenceRanges.flag("K", new BigDecimal("6.8"),
                new BigDecimal("3.5"), new BigDecimal("5.1"));
        assertThat(flag).isEqualTo("PANIC_HIGH");
    }

    @Test
    @DisplayName("A value just outside the reference band is high, not panic")
    void highButNotPanic() {
        String flag = ReferenceRanges.flag("K", new BigDecimal("5.4"),
                new BigDecimal("3.5"), new BigDecimal("5.1"));
        assertThat(flag).isEqualTo("HIGH");
    }

    @Test
    @DisplayName("A panic result cannot be released before the clinician has been called")
    void panicNeedsCallBeforeRelease() {
        LabResult result = new LabResult(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                "K", "Potassium", new BigDecimal("6.8"), null, "mmol/L",
                new BigDecimal("3.5"), new BigDecimal("5.1"), UUID.randomUUID(), "ANALYSER");

        assertThatThrownBy(() -> result.verify(UUID.randomUUID()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("panic value");
    }

    @Test
    @DisplayName("A panic result cannot be verified by the person who entered it")
    void panicNeedsSecondPerson() {
        UUID technician = UUID.randomUUID();
        LabResult result = new LabResult(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                "K", "Potassium", new BigDecimal("6.8"), null, "mmol/L",
                new BigDecimal("3.5"), new BigDecimal("5.1"), technician, "MANUAL");
        result.recordCriticalCall("Dr Mekonnen, extension 2214");

        assertThatThrownBy(() -> result.verify(technician))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("second person");
    }

    @Test
    @DisplayName("A delta check catches a swing that usually means the wrong tube")
    void deltaCheck() {
        assertThat(ReferenceRanges.failsDeltaCheck(new BigDecimal("4.4"), new BigDecimal("6.8"),
                new BigDecimal("30"))).isTrue();
        assertThat(ReferenceRanges.failsDeltaCheck(new BigDecimal("4.4"), new BigDecimal("4.6"),
                new BigDecimal("30"))).isFalse();
    }

    @Test
    @DisplayName("A barcode keyed in by hand is rejected when the check digit does not match")
    void barcodeCheckDigit() {
        BarcodeGenerator generator = new BarcodeGenerator();
        String barcode = generator.next("SMP");
        assertThat(BarcodeGenerator.isValid(barcode)).isTrue();

        String mistyped = barcode.substring(0, barcode.length() - 1)
                + ((barcode.charAt(barcode.length() - 1) - '0' + 3) % 10);
        assertThat(BarcodeGenerator.isValid(mistyped)).isFalse();
    }
}
