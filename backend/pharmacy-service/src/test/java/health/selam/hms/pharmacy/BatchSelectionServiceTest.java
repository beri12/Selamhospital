package health.selam.hms.pharmacy;

import static org.assertj.core.api.Assertions.assertThat;

import health.selam.hms.pharmacy.domain.MedicineBatch;
import health.selam.hms.pharmacy.domain.PharmacyStock;
import health.selam.hms.pharmacy.service.BatchSelectionService;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class BatchSelectionServiceTest {

    private final BatchSelectionService service = new BatchSelectionService();
    private final LocalDate today = LocalDate.of(2026, 12, 9);
    private final UUID medicineId = UUID.randomUUID();
    private final UUID facilityId = UUID.randomUUID();
    private final UUID warehouseId = UUID.randomUUID();
    private final UUID organizationId = UUID.randomUUID();

    @Test
    @DisplayName("The batch that expires first is dispensed first")
    void firstExpiringFirstOut() {
        MedicineBatch soon = batch("PC-1184", LocalDate.of(2027, 1, 18));
        MedicineBatch later = batch("PC-1201", LocalDate.of(2028, 6, 30));
        PharmacyStock soonStock = stock(soon, "60");
        PharmacyStock laterStock = stock(later, "980");

        BatchSelectionService.Plan plan = service.plan(
                List.of(laterStock, soonStock),
                Map.of(soon.getId(), soon, later.getId(), later),
                new BigDecimal("20"), today);

        assertThat(plan.complete()).isTrue();
        assertThat(plan.allocations()).hasSize(1);
        assertThat(plan.allocations().get(0).batchNumber()).isEqualTo("PC-1184");
    }

    @Test
    @DisplayName("A request larger than one batch draws on the next one and reports no shortfall")
    void splitsAcrossBatches() {
        MedicineBatch soon = batch("PC-1184", LocalDate.of(2027, 1, 18));
        MedicineBatch later = batch("PC-1201", LocalDate.of(2028, 6, 30));
        PharmacyStock soonStock = stock(soon, "15");
        PharmacyStock laterStock = stock(later, "100");

        BatchSelectionService.Plan plan = service.plan(
                List.of(soonStock, laterStock),
                Map.of(soon.getId(), soon, later.getId(), later),
                new BigDecimal("40"), today);

        assertThat(plan.allocations()).hasSize(2);
        assertThat(plan.shortfall()).isEqualByComparingTo("0");
        assertThat(plan.complete()).isTrue();
    }

    @Test
    @DisplayName("An expired batch is never chosen, and the shortfall is reported honestly")
    void expiredBatchIsSkipped() {
        MedicineBatch expired = batch("AM-0942", LocalDate.of(2026, 10, 1));
        PharmacyStock expiredStock = stock(expired, "500");

        BatchSelectionService.Plan plan = service.plan(
                List.of(expiredStock), Map.of(expired.getId(), expired), new BigDecimal("10"), today);

        assertThat(plan.allocations()).isEmpty();
        assertThat(plan.complete()).isFalse();
        assertThat(plan.shortfall()).isEqualByComparingTo("10");
    }

    @Test
    @DisplayName("Reserved units are not available to a second counter")
    void reservationHoldsStock() {
        MedicineBatch b = batch("SB-2291", LocalDate.of(2028, 2, 8));
        PharmacyStock s = stock(b, "8");
        s.reserve(new BigDecimal("6"));

        BatchSelectionService.Plan plan = service.plan(
                List.of(s), Map.of(b.getId(), b), new BigDecimal("5"), today);

        assertThat(plan.complete()).isFalse();
        assertThat(plan.allocations().get(0).quantity()).isEqualByComparingTo("2");
        assertThat(plan.shortfall()).isEqualByComparingTo("3");
    }

    private MedicineBatch batch(String number, LocalDate expiry) {
        return new MedicineBatch(UUID.randomUUID(), medicineId, organizationId, number, expiry,
                new BigDecimal("2.00"), new BigDecimal("3.20"));
    }

    private PharmacyStock stock(MedicineBatch batch, String quantity) {
        return new PharmacyStock(UUID.randomUUID(), facilityId, warehouseId, batch.getId(),
                new BigDecimal(quantity));
    }
}
