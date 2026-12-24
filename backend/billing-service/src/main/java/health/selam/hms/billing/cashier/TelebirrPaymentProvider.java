package health.selam.hms.billing.cashier;

import java.math.BigDecimal;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Where the Telebirr mobile money channel plugs in. No client is connected
 * yet: merchant eligibility, API access, signing keys and settlement rules have
 * to be confirmed with the provider first. Until then the channel answers
 * UNAVAILABLE and nothing is recorded as paid, so a cashier never sees a
 * payment that did not happen.
 */
@Component
public class TelebirrPaymentProvider implements PaymentProvider {

    private static final Logger log = LoggerFactory.getLogger(TelebirrPaymentProvider.class);

    private final boolean configured;

    public TelebirrPaymentProvider(@Value("${selam.payments.telebirr.base-url:}") String baseUrl) {
        this.configured = baseUrl != null && !baseUrl.isBlank();
    }

    @Override
    public String name() {
        return "TELEBIRR";
    }

    @Override
    public Outcome charge(BigDecimal amount, String currency, String reference, String idempotencyKey) {
        if (configured) {
            // The live call would sign the request with the merchant key and send the
            // idempotency key as the merchant order identifier, so a retry resolves to
            // the same transaction at the provider. It is not written yet.
            log.warn("A Telebirr address is configured, but no Telebirr client is built; the payment was not sent");
        }
        return new Outcome(Status.UNAVAILABLE, null);
    }
}
