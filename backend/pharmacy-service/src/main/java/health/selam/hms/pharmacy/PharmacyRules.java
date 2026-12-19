package health.selam.hms.pharmacy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/**
 * First expiring, first out. Waste in a hospital pharmacy comes from dispensing
 * the newest box because it is at the front of the shelf, so the system picks
 * the batch and the pharmacist sees which one before dispensing.
 */
public final class PharmacyRules {

    /** Stock of one batch at one dispensing point. */
    public record Lot(UUID stockId, UUID batchId, String batchNumber, LocalDate expiry, String batchStatus,
                      BigDecimal available, BigDecimal reserved) {

        public BigDecimal free() {
            return available.subtract(reserved);
        }

        /** Active, and not expired: a batch expiring today is not given out. */
        public boolean dispensable(LocalDate today) {
            return "ACTIVE".equals(batchStatus) && expiry.isAfter(today);
        }
    }

    public record Allocation(UUID stockId, UUID batchId, String batchNumber, LocalDate expiry, BigDecimal quantity) {}

    /** A shortfall is returned rather than hidden, so the counter can offer a partial dispense. */
    public record Plan(List<Allocation> allocations, BigDecimal shortfall) {

        public boolean complete() {
            return shortfall.signum() == 0;
        }

        public BigDecimal planned() {
            return allocations.stream().map(Allocation::quantity).reduce(BigDecimal.ZERO, BigDecimal::add);
        }
    }

    /** Draws on the batch that expires first, then the next. Expired, recalled and reserved stock is never used. */
    public static Plan plan(List<Lot> lots, BigDecimal requested, LocalDate today) {
        List<Allocation> allocations = new ArrayList<>();
        BigDecimal remaining = requested;
        List<Lot> usable = lots.stream()
                .filter(l -> l.dispensable(today) && l.free().signum() > 0)
                .sorted(Comparator.comparing(Lot::expiry).thenComparing(Lot::batchNumber))
                .toList();
        for (Lot lot : usable) {
            if (remaining.signum() <= 0) {
                break;
            }
            BigDecimal take = lot.free().min(remaining);
            allocations.add(new Allocation(lot.stockId(), lot.batchId(), lot.batchNumber(), lot.expiry(), take));
            remaining = remaining.subtract(take);
        }
        return new Plan(allocations, remaining.max(BigDecimal.ZERO));
    }

    /** Batches inside this window are shown to the inventory officer for action. */
    public static boolean expiringSoon(LocalDate expiry, LocalDate today, int days) {
        return expiry.isBefore(today.plusDays(days));
    }

    /** An item's state as far as its prescription's state depends on it. */
    public record ItemState(String status, BigDecimal dispensed) {}

    /**
     * A prescription's state follows its items: cancelled when every item was
     * rejected, dispensed when every item still wanted was given in full, partly
     * dispensed once anything was given, in preparation once an item is verified.
     */
    public static String prescriptionStatus(List<ItemState> items) {
        List<ItemState> wanted = items.stream().filter(i -> !"REJECTED".equals(i.status())).toList();
        if (wanted.isEmpty()) {
            return "CANCELLED";
        }
        if (wanted.stream().allMatch(i -> "DISPENSED".equals(i.status()))) {
            return "DISPENSED";
        }
        if (items.stream().anyMatch(i -> i.dispensed().signum() > 0)) {
            return "PARTIALLY_DISPENSED";
        }
        if (wanted.stream().anyMatch(i -> "VERIFIED".equals(i.status()))) {
            return "IN_PREPARATION";
        }
        return "NEW";
    }

    private PharmacyRules() {}
}
