package health.selam.hms.billing.service;

import java.math.BigDecimal;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Adapter for a mobile money provider. The core billing code knows nothing
 * about any particular provider, which is what lets a second one be added
 * without touching the invoice rules.
 *
 * Provider availability, merchant eligibility, API access and settlement rules
 * must be confirmed with the provider before this is pointed at production.
 */
@Component
public class TelebirrPaymentProvider implements PaymentService.PaymentProvider {

    private final String baseUrl;
    private final String merchantId;

    public TelebirrPaymentProvider(@Value("${selam.payments.telebirr.base-url:}") String baseUrl,
                                   @Value("${selam.payments.telebirr.merchant-id:}") String merchantId) {
        this.baseUrl = baseUrl;
        this.merchantId = merchantId;
    }

    @Override
    public String name() {
        return "TELEBIRR";
    }

    @Override
    public String charge(BigDecimal amount, String reference, String idempotencyKey) {
        if (baseUrl == null || baseUrl.isBlank()) {
            // Not configured. Saying so is better than pretending a payment succeeded.
            return "UNAVAILABLE";
        }
        // The live call signs the request with the merchant key and posts the
        // idempotency key as the merchant order identifier, so a retry resolves
        // to the same transaction at the provider.
        throw new UnsupportedOperationException(
                "Connect the Telebirr client here once merchant credentials are issued.");
    }
}
