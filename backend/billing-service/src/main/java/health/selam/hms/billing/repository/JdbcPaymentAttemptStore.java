package health.selam.hms.billing.repository;

import health.selam.hms.billing.service.PaymentService;
import health.selam.hms.common.tenant.TenantContext;
import java.sql.Timestamp;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Stores payment attempts in the {@code payments} table. The organisation,
 * facility and currency are copied from the invoice row, never from the
 * request, so a payment can only ever land against the invoice's own tenant.
 * The unique index on the idempotency key is the final guard against a double
 * charge if two requests race past the lookup.
 */
@Repository
public class JdbcPaymentAttemptStore implements PaymentService.PaymentAttemptStore {

    private final JdbcTemplate jdbc;

    public JdbcPaymentAttemptStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<PaymentService.PaymentAttempt> findByIdempotencyKey(String key) {
        return jdbc.query("""
                SELECT id, invoice_id, payment_method, amount, idempotency_key, provider_reference, status, created_at
                  FROM payments
                 WHERE idempotency_key = ? AND organization_id = ?
                """, (rs, i) -> new PaymentService.PaymentAttempt(
                        rs.getObject("id", UUID.class),
                        rs.getObject("invoice_id", UUID.class),
                        rs.getString("payment_method"),
                        rs.getBigDecimal("amount"),
                        rs.getString("idempotency_key"),
                        rs.getString("provider_reference"),
                        rs.getString("status"),
                        rs.getTimestamp("created_at").toInstant()),
                key, TenantContext.organizationId())
                .stream().findFirst();
    }

    @Override
    public PaymentService.PaymentAttempt save(PaymentService.PaymentAttempt attempt) {
        int rows = jdbc.update("""
                INSERT INTO payments (id, invoice_id, organization_id, facility_id, payment_method,
                                      provider_reference, idempotency_key, amount, currency, status,
                                      taken_by, paid_at, created_at)
                SELECT ?, i.id, i.organization_id, i.facility_id, ?, ?, ?, ?, i.currency, ?, ?, ?, ?
                  FROM invoices i
                 WHERE i.id = ? AND i.organization_id = ?
                """,
                attempt.id(), attempt.method(), attempt.providerReference(), attempt.idempotencyKey(),
                attempt.amount(), attempt.status(), TenantContext.require().userId(),
                "SUCCEEDED".equals(attempt.status()) ? Timestamp.from(attempt.at()) : null,
                Timestamp.from(attempt.at()),
                attempt.invoiceId(), TenantContext.organizationId());
        if (rows != 1) {
            throw new IllegalStateException("Invoice " + attempt.invoiceId() + " not found for this organisation.");
        }
        return attempt;
    }
}
