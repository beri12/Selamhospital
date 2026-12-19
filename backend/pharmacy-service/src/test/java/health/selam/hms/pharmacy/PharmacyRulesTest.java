package health.selam.hms.pharmacy;

import static org.assertj.core.api.Assertions.assertThat;

import health.selam.hms.pharmacy.PharmacyRules.Lot;
import health.selam.hms.pharmacy.PharmacyRules.Plan;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PharmacyRulesTest {

    private final LocalDate today = LocalDate.of(2026, 12, 9);

    @Test
    @DisplayName("The batch that expires first is dispensed first")
    void firstExpiringFirstOut() {
        Plan plan = PharmacyRules.plan(List.of(lot("PC-1201", "2028-06-30", "980"), lot("PC-1184", "2027-01-18", "60")),
                new BigDecimal("20"), today);
        assertThat(plan.complete()).isTrue();
        assertThat(plan.allocations()).hasSize(1);
        assertThat(plan.allocations().get(0).batchNumber()).isEqualTo("PC-1184");
    }

    @Test
    @DisplayName("A request larger than one batch draws on the next one and reports no shortfall")
    void splitsAcrossBatches() {
        Plan plan = PharmacyRules.plan(List.of(lot("PC-1184", "2027-01-18", "15"), lot("PC-1201", "2028-06-30", "100")),
                new BigDecimal("40"), today);
        assertThat(plan.allocations()).extracting(a -> a.quantity().toPlainString()).containsExactly("15", "25");
        assertThat(plan.shortfall()).isEqualByComparingTo("0");
        assertThat(plan.planned()).isEqualByComparingTo("40");
    }

    @Test
    @DisplayName("Expired, expiring today and recalled batches are never chosen; the shortfall is reported")
    void unusableBatchesAreSkipped() {
        Lot recalled = new Lot(UUID.randomUUID(), UUID.randomUUID(), "RC-1", LocalDate.of(2028, 1, 1), "RECALLED",
                new BigDecimal("50"), BigDecimal.ZERO);
        Plan plan = PharmacyRules.plan(List.of(lot("AM-0942", "2026-10-01", "500"), lot("AM-0950", "2026-12-09", "500"),
                recalled), new BigDecimal("10"), today);
        assertThat(plan.allocations()).isEmpty();
        assertThat(plan.complete()).isFalse();
        assertThat(plan.shortfall()).isEqualByComparingTo("10");
    }

    @Test
    @DisplayName("Reserved units are not available, and a partial plan says what is missing")
    void reservationHoldsStock() {
        Lot l = new Lot(UUID.randomUUID(), UUID.randomUUID(), "SB-2291", LocalDate.of(2028, 2, 8), "ACTIVE",
                new BigDecimal("8"), new BigDecimal("6"));
        Plan plan = PharmacyRules.plan(List.of(l), new BigDecimal("5"), today);
        assertThat(plan.complete()).isFalse();
        assertThat(plan.allocations().get(0).quantity()).isEqualByComparingTo("2");
        assertThat(plan.shortfall()).isEqualByComparingTo("3");
        assertThat(PharmacyRules.expiringSoon(LocalDate.of(2027, 1, 1), today, 90)).isTrue();
        assertThat(PharmacyRules.expiringSoon(LocalDate.of(2027, 6, 1), today, 90)).isFalse();
    }

    @Test
    @DisplayName("A prescription's state follows its items")
    void prescriptionStatusFollowsItems() {
        PharmacyRules.ItemState pending = new PharmacyRules.ItemState("PENDING", BigDecimal.ZERO);
        PharmacyRules.ItemState verified = new PharmacyRules.ItemState("VERIFIED", BigDecimal.ZERO);
        PharmacyRules.ItemState rejected = new PharmacyRules.ItemState("REJECTED", BigDecimal.ZERO);
        PharmacyRules.ItemState part = new PharmacyRules.ItemState("PARTIALLY_DISPENSED", new BigDecimal("4"));
        PharmacyRules.ItemState done = new PharmacyRules.ItemState("DISPENSED", new BigDecimal("10"));
        assertThat(PharmacyRules.prescriptionStatus(List.of(pending, pending))).isEqualTo("NEW");
        assertThat(PharmacyRules.prescriptionStatus(List.of(pending, verified))).isEqualTo("IN_PREPARATION");
        assertThat(PharmacyRules.prescriptionStatus(List.of(verified, part))).isEqualTo("PARTIALLY_DISPENSED");
        assertThat(PharmacyRules.prescriptionStatus(List.of(done, pending))).isEqualTo("PARTIALLY_DISPENSED");
        assertThat(PharmacyRules.prescriptionStatus(List.of(done, rejected))).isEqualTo("DISPENSED");
        assertThat(PharmacyRules.prescriptionStatus(List.of(rejected, rejected))).isEqualTo("CANCELLED");
    }

    private static Lot lot(String number, String expiry, String quantity) {
        return new Lot(UUID.randomUUID(), UUID.randomUUID(), number, LocalDate.parse(expiry), "ACTIVE",
                new BigDecimal(quantity), BigDecimal.ZERO);
    }
}
