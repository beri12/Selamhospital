package health.selam.hms.billing;

import static org.assertj.core.api.Assertions.assertThat;

import health.selam.hms.billing.BillingRules.Tariff;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class BillingRulesTest {

    static final UUID BOLE = UUID.randomUUID();
    static final UUID PIASSA = UUID.randomUUID();
    static final LocalDate JAN_4 = LocalDate.of(2027, 1, 4);

    static Tariff tariff(UUID facility, String payer, String amount, LocalDate from, LocalDate to) {
        return new Tariff(UUID.randomUUID(), "CBC", "Complete blood count", facility, payer, new BigDecimal(amount),
                "ETB", from, to);
    }

    @Test
    @DisplayName("The facility's own price wins over the organisation's; other branches' prices never apply")
    void facilityPriceWins() {
        Tariff org = tariff(null, "CASH", "150", JAN_4.minusDays(30), null);
        Tariff bole = tariff(BOLE, "CASH", "120", JAN_4.minusDays(10), null);
        Tariff piassa = tariff(PIASSA, "CASH", "90", JAN_4.minusDays(10), null);
        List<Tariff> all = List.of(org, bole, piassa);
        assertThat(BillingRules.choose(all, BOLE, "CASH", JAN_4)).contains(bole);
        assertThat(BillingRules.choose(all, UUID.randomUUID(), "CASH", JAN_4)).contains(org);
    }

    @Test
    @DisplayName("The price in force on the day of the service, ends inclusive; none in force means no price")
    void priceInForce() {
        Tariff old = tariff(null, "CASH", "100", JAN_4.minusDays(30), JAN_4.minusDays(1));
        Tariff current = tariff(null, "CASH", "150", JAN_4, null);
        Tariff insurance = tariff(null, "INSURANCE", "200", JAN_4.minusDays(30), null);
        List<Tariff> all = List.of(old, current, insurance);
        assertThat(BillingRules.choose(all, BOLE, "CASH", JAN_4.minusDays(1))).contains(old);
        assertThat(BillingRules.choose(all, BOLE, "CASH", JAN_4)).contains(current);
        assertThat(BillingRules.choose(all, BOLE, "CASH", JAN_4.minusDays(31))).isEmpty();
        assertThat(BillingRules.choose(List.of(insurance), BOLE, "CASH", JAN_4)).isEmpty();
    }

    @Test
    @DisplayName("Line totals round to the cent; statuses follow what is paid")
    void totalsAndStatus() {
        assertThat(BillingRules.lineTotal(new BigDecimal("2.3333"), new BigDecimal("3"))).isEqualByComparingTo("7.00");
        assertThat(BillingRules.lineTotal(new BigDecimal("12.50"), new BigDecimal("21"))).isEqualByComparingTo("262.50");
        assertThat(BillingRules.paymentStatus(new BigDecimal("100"), BigDecimal.ZERO)).isEqualTo("ISSUED");
        assertThat(BillingRules.paymentStatus(new BigDecimal("100"), new BigDecimal("40"))).isEqualTo("PART_PAID");
        assertThat(BillingRules.paymentStatus(new BigDecimal("100"), new BigDecimal("100.00"))).isEqualTo("PAID");
        assertThat(BillingRules.paymentStatus(BigDecimal.ZERO, BigDecimal.ZERO)).isEqualTo("PAID");
    }

    @Test
    @DisplayName("Payments are positive whole cents; change and the drawer's expected cash add up")
    void cash() {
        assertThat(BillingRules.isPayable(new BigDecimal("10.50"))).isTrue();
        assertThat(BillingRules.isPayable(new BigDecimal("10.500"))).isTrue();
        assertThat(BillingRules.isPayable(new BigDecimal("10.505"))).isFalse();
        assertThat(BillingRules.isPayable(BigDecimal.ZERO)).isFalse();
        assertThat(BillingRules.change(new BigDecimal("500"), new BigDecimal("412.50"))).isEqualByComparingTo("87.50");
        assertThat(BillingRules.expectedCash(new BigDecimal("200"), new BigDecimal("412.50")))
                .isEqualByComparingTo("612.50");
    }

    @Test
    @DisplayName("Numbers carry the facility, the kind and the year")
    void numbers() {
        assertThat(BillingRules.number("BOLE", "INV", 2027, 42)).isEqualTo("BOLE-INV-2027-000042");
        assertThat(BillingRules.number("BOLE", "RCT", 2027, 1234567)).isEqualTo("BOLE-RCT-2027-1234567");
    }
}
