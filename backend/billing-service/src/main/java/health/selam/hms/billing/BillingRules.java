package health.selam.hms.billing;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** The billing decisions that need no database: which price applies, totals, statuses, change and cash. */
public final class BillingRules {

    /** An approved price, as the organisation service published it. */
    public record Tariff(UUID id, String serviceCode, String serviceName, UUID facilityId, String payerCategory,
                         BigDecimal amount, String currency, LocalDate effectiveFrom, LocalDate effectiveTo) {

        public boolean inForceOn(LocalDate day) {
            return !effectiveFrom.isAfter(day) && (effectiveTo == null || !effectiveTo.isBefore(day));
        }
    }

    private BillingRules() {}

    /**
     * The price for a service at a facility on a day: the facility's own tariff
     * wins over the organisation's. Empty when none is in force; billing then
     * waits for one and never guesses.
     */
    public static Optional<Tariff> choose(List<Tariff> tariffs, UUID facilityId, String payerCategory, LocalDate day) {
        return tariffs.stream()
                .filter(t -> t.payerCategory().equals(payerCategory))
                .filter(t -> t.facilityId() == null || t.facilityId().equals(facilityId))
                .filter(t -> t.inForceOn(day))
                .min(Comparator.comparing((Tariff t) -> t.facilityId() == null)
                        .thenComparing(Tariff::effectiveFrom, Comparator.reverseOrder()));
    }

    /** Unit price times quantity, to the cent. */
    public static BigDecimal lineTotal(BigDecimal unitPrice, BigDecimal quantity) {
        return money(unitPrice.multiply(quantity));
    }

    public static BigDecimal money(BigDecimal amount) {
        return amount.setScale(2, RoundingMode.HALF_UP);
    }

    /** An issued invoice's state from what it totals and what has been paid against it. */
    public static String paymentStatus(BigDecimal total, BigDecimal paid) {
        if (paid.compareTo(total) >= 0) {
            return "PAID";
        }
        return paid.signum() > 0 ? "PART_PAID" : "ISSUED";
    }

    /** True when an amount is positive and in whole cents. */
    public static boolean isPayable(BigDecimal amount) {
        return amount.signum() > 0 && amount.stripTrailingZeros().scale() <= 2;
    }

    public static BigDecimal change(BigDecimal tendered, BigDecimal amount) {
        return tendered.subtract(amount);
    }

    /** The cash a drawer should hold at the end of a shift. */
    public static BigDecimal expectedCash(BigDecimal openingFloat, BigDecimal cashTaken) {
        return openingFloat.add(cashTaken);
    }

    /** BOLE-INV-2027-000042: the facility's code, the kind, the year, and the number within that year. */
    public static String number(String facilityCode, String kind, int year, long value) {
        return "%s-%s-%d-%06d".formatted(facilityCode, kind, year, value);
    }
}
