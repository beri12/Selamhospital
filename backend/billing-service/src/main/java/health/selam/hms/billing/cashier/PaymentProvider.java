package health.selam.hms.billing.cashier;

import java.math.BigDecimal;

/** A payment channel outside the counter, implemented once per provider. */
public interface PaymentProvider {

    enum Status { SUCCEEDED, PENDING, UNAVAILABLE }

    record Outcome(Status status, String providerReference) {}

    String name();

    /**
     * PENDING is a real outcome, not an error: a provider that has not
     * confirmed must not be guessed at. UNAVAILABLE means the channel is not
     * connected or not answering, and nothing was taken.
     */
    Outcome charge(BigDecimal amount, String currency, String reference, String idempotencyKey);
}
