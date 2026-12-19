package health.selam.hms.billing.service;

import health.selam.hms.billing.domain.Invoice;
import health.selam.hms.common.error.ConflictException;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Payment handling. The rule that matters is that a retry must never take the
 * money twice, so every attempt carries an idempotency key and a repeat of the
 * same key returns the first result rather than charging again.
 */
@Service
public class PaymentService {

    private static final Logger log = LoggerFactory.getLogger(PaymentService.class);

    public record PaymentAttempt(UUID id, UUID invoiceId, String method, BigDecimal amount,
                                 String idempotencyKey, String providerReference, String status, Instant at) {}

    public interface PaymentAttemptStore {

        Optional<PaymentAttempt> findByIdempotencyKey(String key);

        PaymentAttempt save(PaymentAttempt attempt);
    }

    /** A provider adapter, implemented once per payment channel. */
    public interface PaymentProvider {

        String name();

        /** PENDING is a real outcome, not an error. A provider that times out must not be guessed at. */
        String charge(BigDecimal amount, String reference, String idempotencyKey);
    }

    private final PaymentAttemptStore store;

    public PaymentService(PaymentAttemptStore store) {
        this.store = store;
    }

    public PaymentAttempt take(Invoice invoice, PaymentProvider provider, BigDecimal amount,
                               String idempotencyKey, String providerReference) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new ConflictException("IDEMPOTENCY_KEY_REQUIRED",
                    "Every payment attempt needs an idempotency key.");
        }

        Optional<PaymentAttempt> existing = store.findByIdempotencyKey(idempotencyKey);
        if (existing.isPresent()) {
            log.info("Repeat of payment attempt {} returned the original outcome {}",
                    idempotencyKey, existing.get().status());
            return existing.get();
        }

        if (amount.signum() <= 0) {
            throw new ConflictException("INVALID_AMOUNT", "A payment must be greater than zero.");
        }
        if (amount.compareTo(invoice.outstanding()) > 0) {
            throw new ConflictException("OVERPAYMENT",
                    "That is more than the outstanding balance of " + invoice.outstanding() + ".");
        }

        String outcome = provider.charge(amount, providerReference, idempotencyKey);
        PaymentAttempt attempt = new PaymentAttempt(UUID.randomUUID(), invoice.getId(), provider.name(),
                amount, idempotencyKey, providerReference, outcome, Instant.now());
        store.save(attempt);

        if ("SUCCEEDED".equals(outcome)) {
            invoice.applyPayment(amount);
        } else if ("PENDING".equals(outcome)) {
            log.warn("Payment {} on invoice {} is pending with {}. Do not take a second payment.",
                    idempotencyKey, invoice.getInvoiceNumber(), provider.name());
        }
        return attempt;
    }

    public BigDecimal changeDue(BigDecimal tendered, BigDecimal due) {
        return tendered.subtract(due).max(BigDecimal.ZERO);
    }
}
