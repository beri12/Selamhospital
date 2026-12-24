package health.selam.hms.billing.cashier;

import health.selam.hms.billing.cashier.CashierDtos.MethodTotal;
import health.selam.hms.billing.cashier.CashierDtos.ShiftPayment;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/** Cashier shifts (the cash_registers table) and the payments taken in them. */
@Repository
public class CashierStore {

    public record Shift(UUID id, UUID organizationId, UUID facilityId, String counterName, UUID openedBy,
                        String openedByName, Instant openedAt, BigDecimal openingFloat, BigDecimal countedCash,
                        BigDecimal expectedCash, BigDecimal variance, String varianceNote, String closedByName,
                        Instant closedAt) {

        public boolean open() {
            return closedAt == null;
        }
    }

    public record Payment(UUID id, UUID invoiceId, UUID organizationId, UUID facilityId, String method,
                          String providerReference, String idempotencyKey, BigDecimal amount, String currency,
                          String status, UUID shiftId, UUID takenBy, String takenByName, BigDecimal tendered,
                          BigDecimal changeGiven, String receiptNumber, Instant paidAt) {}

    private final NamedParameterJdbcTemplate jdbc;

    public CashierStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Opens a shift. False when this cashier already has one open here. */
    public boolean openShift(UUID id, UUID organizationId, UUID facilityId, String counterName, UUID by, String byName,
                             BigDecimal openingFloat, Instant at) {
        return jdbc.update("""
                INSERT INTO cash_registers (id, organization_id, facility_id, counter_name, opened_by, opened_by_name,
                    opening_float, opened_at)
                VALUES (:id, :org, :f, :counter, :by, :byName, :float, :at)
                ON CONFLICT (facility_id, opened_by) WHERE closed_at IS NULL DO NOTHING""",
                new MapSqlParameterSource("id", id).addValue("org", organizationId).addValue("f", facilityId)
                        .addValue("counter", counterName).addValue("by", by).addValue("byName", byName)
                        .addValue("float", openingFloat).addValue("at", Timestamp.from(at))) > 0;
    }

    public Optional<Shift> openShiftOf(UUID organizationId, UUID facilityId, UUID cashier) {
        return jdbc.query("""
                SELECT * FROM cash_registers
                WHERE organization_id = :org AND facility_id = :f AND opened_by = :by AND closed_at IS NULL""",
                new MapSqlParameterSource("org", organizationId).addValue("f", facilityId).addValue("by", cashier),
                CashierStore::shift).stream().findFirst();
    }

    /** The cashier's open shift, locked, so a payment and the shift's close run one after the other. */
    public Optional<Shift> lockOpenShiftOf(UUID organizationId, UUID facilityId, UUID cashier) {
        return jdbc.query("""
                SELECT * FROM cash_registers
                WHERE organization_id = :org AND facility_id = :f AND opened_by = :by AND closed_at IS NULL
                FOR UPDATE""",
                new MapSqlParameterSource("org", organizationId).addValue("f", facilityId).addValue("by", cashier),
                CashierStore::shift).stream().findFirst();
    }

    public Optional<Shift> findShift(UUID organizationId, UUID facilityId, UUID id) {
        return jdbc.query("SELECT * FROM cash_registers WHERE id = :id AND organization_id = :org AND facility_id = :f",
                new MapSqlParameterSource("id", id).addValue("org", organizationId).addValue("f", facilityId),
                CashierStore::shift).stream().findFirst();
    }

    public Optional<Shift> lockShift(UUID organizationId, UUID facilityId, UUID id) {
        return jdbc.query("""
                SELECT * FROM cash_registers WHERE id = :id AND organization_id = :org AND facility_id = :f
                FOR UPDATE""",
                new MapSqlParameterSource("id", id).addValue("org", organizationId).addValue("f", facilityId),
                CashierStore::shift).stream().findFirst();
    }

    public List<Shift> recentShifts(UUID organizationId, UUID facilityId, int limit) {
        return jdbc.query("""
                SELECT * FROM cash_registers WHERE organization_id = :org AND facility_id = :f
                ORDER BY opened_at DESC LIMIT :limit""",
                new MapSqlParameterSource("org", organizationId).addValue("f", facilityId).addValue("limit", limit),
                CashierStore::shift);
    }

    public void closeShift(UUID id, BigDecimal counted, BigDecimal expected, BigDecimal variance, String note,
                           UUID by, String byName, Instant at) {
        jdbc.update("""
                UPDATE cash_registers SET counted_cash = :counted, expected_cash = :expected, variance = :variance,
                    variance_note = :note, closed_by = :by, closed_by_name = :byName, closed_at = :at
                WHERE id = :id AND closed_at IS NULL""",
                new MapSqlParameterSource("id", id).addValue("counted", counted).addValue("expected", expected)
                        .addValue("variance", variance).addValue("note", note).addValue("by", by)
                        .addValue("byName", byName).addValue("at", Timestamp.from(at)));
    }

    public List<MethodTotal> totals(UUID shiftId) {
        return jdbc.query("""
                SELECT payment_method, COUNT(*) AS n, SUM(amount) AS total FROM payments
                WHERE cash_register_id = :id AND status = 'SUCCEEDED'
                GROUP BY payment_method ORDER BY payment_method""",
                new MapSqlParameterSource("id", shiftId), (rs, n) -> new MethodTotal(rs.getString("payment_method"),
                        rs.getInt("n"), rs.getBigDecimal("total")));
    }

    public List<ShiftPayment> shiftPayments(UUID shiftId) {
        return jdbc.query("""
                SELECT p.*, i.invoice_number, i.patient_id FROM payments p JOIN invoices i ON i.id = p.invoice_id
                WHERE p.cash_register_id = :id AND p.status = 'SUCCEEDED' ORDER BY p.paid_at, p.receipt_number""",
                new MapSqlParameterSource("id", shiftId), (rs, n) -> new ShiftPayment(rs.getObject("id", UUID.class),
                        rs.getString("receipt_number"), rs.getObject("invoice_id", UUID.class),
                        rs.getString("invoice_number"), rs.getObject("patient_id", UUID.class),
                        rs.getString("payment_method"), rs.getBigDecimal("amount"), rs.getString("currency"),
                        rs.getString("provider_reference"), rs.getTimestamp("paid_at").toInstant()));
    }

    public Optional<Payment> byIdempotencyKey(String key) {
        return jdbc.query("SELECT * FROM payments WHERE idempotency_key = :key",
                new MapSqlParameterSource("key", key), CashierStore::payment).stream().findFirst();
    }

    public Optional<Payment> findPayment(UUID organizationId, UUID facilityId, UUID id) {
        return jdbc.query("SELECT * FROM payments WHERE id = :id AND organization_id = :org AND facility_id = :f",
                new MapSqlParameterSource("id", id).addValue("org", organizationId).addValue("f", facilityId),
                CashierStore::payment).stream().findFirst();
    }

    public void insertPayment(Payment p, Instant createdAt) {
        jdbc.update("""
                INSERT INTO payments (id, invoice_id, organization_id, facility_id, payment_method, provider_reference,
                    idempotency_key, amount, currency, status, cash_register_id, taken_by, taken_by_name, tendered,
                    change_given, receipt_number, paid_at, created_at)
                VALUES (:id, :invoice, :org, :f, :method, :reference, :key, :amount, :currency, :status, :shift, :by,
                    :byName, :tendered, :change, :receipt, :paidAt, :createdAt)""",
                new MapSqlParameterSource("id", p.id()).addValue("invoice", p.invoiceId())
                        .addValue("org", p.organizationId()).addValue("f", p.facilityId())
                        .addValue("method", p.method()).addValue("reference", p.providerReference())
                        .addValue("key", p.idempotencyKey()).addValue("amount", p.amount())
                        .addValue("currency", p.currency()).addValue("status", p.status())
                        .addValue("shift", p.shiftId()).addValue("by", p.takenBy())
                        .addValue("byName", p.takenByName()).addValue("tendered", p.tendered())
                        .addValue("change", p.changeGiven()).addValue("receipt", p.receiptNumber())
                        .addValue("paidAt", Timestamp.from(p.paidAt())).addValue("createdAt", Timestamp.from(createdAt)));
    }

    /** What had been paid on the invoice up to and including this payment. */
    public BigDecimal paidThrough(UUID invoiceId, Instant paidAt, String receiptNumber) {
        return jdbc.queryForObject("""
                SELECT COALESCE(SUM(amount), 0) FROM payments
                WHERE invoice_id = :invoice AND status = 'SUCCEEDED'
                  AND (paid_at < :at OR (paid_at = :at AND receipt_number <= :receipt))""",
                new MapSqlParameterSource("invoice", invoiceId).addValue("at", Timestamp.from(paidAt))
                        .addValue("receipt", receiptNumber), BigDecimal.class);
    }

    private static Shift shift(ResultSet rs, int row) throws SQLException {
        Timestamp closed = rs.getTimestamp("closed_at");
        return new Shift(rs.getObject("id", UUID.class), rs.getObject("organization_id", UUID.class),
                rs.getObject("facility_id", UUID.class), rs.getString("counter_name"),
                rs.getObject("opened_by", UUID.class), rs.getString("opened_by_name"),
                rs.getTimestamp("opened_at").toInstant(), rs.getBigDecimal("opening_float"),
                rs.getBigDecimal("counted_cash"), rs.getBigDecimal("expected_cash"), rs.getBigDecimal("variance"),
                rs.getString("variance_note"), rs.getString("closed_by_name"),
                closed == null ? null : closed.toInstant());
    }

    private static Payment payment(ResultSet rs, int row) throws SQLException {
        return new Payment(rs.getObject("id", UUID.class), rs.getObject("invoice_id", UUID.class),
                rs.getObject("organization_id", UUID.class), rs.getObject("facility_id", UUID.class),
                rs.getString("payment_method"), rs.getString("provider_reference"), rs.getString("idempotency_key"),
                rs.getBigDecimal("amount"), rs.getString("currency"), rs.getString("status"),
                rs.getObject("cash_register_id", UUID.class), rs.getObject("taken_by", UUID.class),
                rs.getString("taken_by_name"), rs.getBigDecimal("tendered"), rs.getBigDecimal("change_given"),
                rs.getString("receipt_number"), rs.getTimestamp("paid_at").toInstant());
    }
}
