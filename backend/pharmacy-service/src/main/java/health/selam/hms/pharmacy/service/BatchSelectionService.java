package health.selam.hms.pharmacy.service;

import health.selam.hms.pharmacy.domain.MedicineBatch;
import health.selam.hms.pharmacy.domain.PharmacyStock;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * First expiring, first out. Waste in a hospital pharmacy comes from dispensing
 * the newest box because it is at the front of the shelf, so the system picks
 * the batch and the pharmacist confirms it.
 */
@Service
public class BatchSelectionService {

    public record Allocation(UUID stockId, UUID batchId, String batchNumber, LocalDate expiry,
                             BigDecimal quantity, BigDecimal unitPrice) {}

    public record Plan(List<Allocation> allocations, BigDecimal shortfall, boolean complete) {}

    /**
     * Builds a plan that may draw on more than one batch. A shortfall is
     * returned rather than hidden, so the counter can offer a partial dispense.
     */
    public Plan plan(List<PharmacyStock> stocks, Map<UUID, MedicineBatch> batchesById,
                     BigDecimal requested, LocalDate today) {
        List<Allocation> allocations = new ArrayList<>();
        BigDecimal remaining = requested;

        List<PharmacyStock> usable = stocks.stream()
                .filter(s -> {
                    MedicineBatch batch = batchesById.get(s.getMedicineBatchId());
                    return batch != null && batch.isDispensable(today) && s.freeQuantity().signum() > 0;
                })
                .sorted(Comparator.comparing(s -> batchesById.get(s.getMedicineBatchId()).getExpiryDate()))
                .toList();

        for (PharmacyStock stock : usable) {
            if (remaining.signum() <= 0) {
                break;
            }
            MedicineBatch batch = batchesById.get(stock.getMedicineBatchId());
            BigDecimal take = stock.freeQuantity().min(remaining);
            allocations.add(new Allocation(stock.getId(), batch.getId(), batch.getBatchNumber(),
                    batch.getExpiryDate(), take, batch.getSellingPrice()));
            remaining = remaining.subtract(take);
        }

        return new Plan(allocations, remaining.max(BigDecimal.ZERO), remaining.signum() <= 0);
    }

    public BigDecimal totalFor(Plan plan) {
        return plan.allocations().stream()
                .map(a -> a.unitPrice().multiply(a.quantity()))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /** Batches inside this window are shown to the inventory officer for action. */
    public boolean expiringSoon(MedicineBatch batch, LocalDate today, int days) {
        return batch.getExpiryDate().isBefore(today.plusDays(days));
    }
}
