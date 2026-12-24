package health.selam.hms.billing.invoices;

import health.selam.hms.billing.invoices.InvoiceDtos.Charge;
import health.selam.hms.billing.invoices.InvoiceDtos.InvoiceSummary;
import health.selam.hms.billing.invoices.InvoiceDtos.LineView;
import health.selam.hms.billing.invoices.InvoiceDtos.PaymentSummary;
import java.math.BigDecimal;
import java.sql.Date;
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

@Repository
public class InvoiceStore {

    public record Invoice(UUID id, UUID organizationId, UUID facilityId, UUID patientId, UUID encounterId,
                          String invoiceNumber, String status, String currency, BigDecimal total, BigDecimal paid,
                          Instant createdAt, Instant issuedAt, String issuedByName) {

        public BigDecimal outstanding() {
            return total.subtract(paid);
        }
    }

    public record Line(UUID id, String serviceCode, String description, String sourceType, UUID sourceId,
                       BigDecimal quantity, BigDecimal unitPrice, BigDecimal lineTotal, String currency,
                       String status, java.time.LocalDate serviceDate, UUID tariffId, String addedByName,
                       Instant addedAt) {

        public LineView view() {
            return new LineView(id, serviceCode, description, sourceType, sourceId, quantity, unitPrice, lineTotal,
                    currency, status, serviceDate, addedByName, addedAt);
        }
    }

    private final NamedParameterJdbcTemplate jdbc;

    public InvoiceStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * The open invoice for a visit, or the patient's open walk-in invoice when
     * there is no visit, made if there is none. Two charges arriving at once
     * meet on the unique index and share the one invoice.
     */
    public UUID ensureOpen(UUID organizationId, UUID facilityId, UUID patientId, UUID encounterId, Instant at) {
        Optional<UUID> found = openFor(organizationId, facilityId, patientId, encounterId);
        if (found.isPresent()) {
            return found.get();
        }
        String conflict = encounterId == null
                ? "(facility_id, patient_id) WHERE status = 'OPEN' AND encounter_id IS NULL"
                : "(encounter_id) WHERE status = 'OPEN' AND encounter_id IS NOT NULL";
        jdbc.update("""
                INSERT INTO invoices (id, organization_id, facility_id, patient_id, encounter_id, status, created_at)
                VALUES (:id, :org, :f, :patient, :encounter, 'OPEN', :at)
                ON CONFLICT %s DO NOTHING""".formatted(conflict),
                new MapSqlParameterSource("id", UUID.randomUUID()).addValue("org", organizationId)
                        .addValue("f", facilityId).addValue("patient", patientId).addValue("encounter", encounterId)
                        .addValue("at", Timestamp.from(at)));
        return openFor(organizationId, facilityId, patientId, encounterId).orElseThrow();
    }

    private Optional<UUID> openFor(UUID organizationId, UUID facilityId, UUID patientId, UUID encounterId) {
        String where = encounterId == null
                ? "facility_id = :f AND patient_id = :patient AND encounter_id IS NULL"
                : "encounter_id = :encounter";
        return jdbc.queryForList("SELECT id FROM invoices WHERE organization_id = :org AND status = 'OPEN' AND "
                        + where, new MapSqlParameterSource("org", organizationId).addValue("f", facilityId)
                        .addValue("patient", patientId).addValue("encounter", encounterId), UUID.class)
                .stream().findFirst();
    }

    /** Any invoice already raised for a visit: whose it is, and where. */
    public Optional<Invoice> encounterOwner(UUID encounterId) {
        return jdbc.query("SELECT * FROM invoices WHERE encounter_id = :e ORDER BY created_at LIMIT 1",
                new MapSqlParameterSource("e", encounterId), InvoiceStore::invoice).stream().findFirst();
    }

    public Optional<Invoice> find(UUID organizationId, UUID facilityId, UUID id) {
        return one("SELECT * FROM invoices WHERE id = :id AND organization_id = :org AND facility_id = :f",
                organizationId, facilityId, id);
    }

    public Optional<Invoice> lock(UUID organizationId, UUID facilityId, UUID id) {
        return one("SELECT * FROM invoices WHERE id = :id AND organization_id = :org AND facility_id = :f FOR UPDATE",
                organizationId, facilityId, id);
    }

    /** Locks an invoice by identifier alone, for charges arriving as events. */
    public Invoice lockById(UUID id) {
        return jdbc.queryForObject("SELECT * FROM invoices WHERE id = :id FOR UPDATE",
                new MapSqlParameterSource("id", id), InvoiceStore::invoice);
    }

    private Optional<Invoice> one(String sql, UUID organizationId, UUID facilityId, UUID id) {
        return jdbc.query(sql, new MapSqlParameterSource("id", id).addValue("org", organizationId)
                .addValue("f", facilityId), InvoiceStore::invoice).stream().findFirst();
    }

    /** Adds a line. False when this source was already billed. */
    public boolean insertLine(UUID invoiceId, Charge c, BigDecimal unitPrice, BigDecimal lineTotal, UUID tariffId,
                              String currency) {
        return jdbc.update("""
                INSERT INTO invoice_lines (id, invoice_id, service_code, description, source_type, source_id,
                    quantity, unit_price, line_total, status, service_date, tariff_id, currency, added_by,
                    added_by_name, added_at, position)
                VALUES (:id, :invoice, :code, :description, :sourceType, :sourceId, :quantity, :unitPrice, :total,
                    :status, :day, :tariff, :currency, :by, :byName, :at,
                    (SELECT COALESCE(MAX(position), 0) + 1 FROM invoice_lines WHERE invoice_id = :invoice))
                ON CONFLICT (source_type, source_id) WHERE source_id IS NOT NULL DO NOTHING""",
                new MapSqlParameterSource("id", UUID.randomUUID()).addValue("invoice", invoiceId)
                        .addValue("code", c.serviceCode()).addValue("description", c.description())
                        .addValue("sourceType", c.sourceType()).addValue("sourceId", c.sourceId())
                        .addValue("quantity", c.quantity()).addValue("unitPrice", unitPrice)
                        .addValue("total", lineTotal).addValue("status", unitPrice == null ? "UNPRICED" : "PRICED")
                        .addValue("day", Date.valueOf(c.serviceDate())).addValue("tariff", tariffId)
                        .addValue("currency", currency).addValue("by", c.addedBy())
                        .addValue("byName", c.addedByName()).addValue("at", Timestamp.from(c.addedAt()))) > 0;
    }

    /** The line billed for this source, and its invoice. */
    public Optional<Line> lineBySource(String sourceType, UUID sourceId) {
        return jdbc.query("SELECT * FROM invoice_lines WHERE source_type = :type AND source_id = :id",
                new MapSqlParameterSource("type", sourceType).addValue("id", sourceId), InvoiceStore::line)
                .stream().findFirst();
    }

    public Optional<UUID> invoiceOfLine(UUID lineId) {
        return jdbc.queryForList("SELECT invoice_id FROM invoice_lines WHERE id = :id",
                new MapSqlParameterSource("id", lineId), UUID.class).stream().findFirst();
    }

    /** Takes a line off an open invoice; the database refuses it on any other. */
    public void deleteLine(UUID lineId) {
        jdbc.update("DELETE FROM invoice_lines WHERE id = :id", new MapSqlParameterSource("id", lineId));
    }

    public void insertDeferral(UUID id, Invoice invoice, String reason, int charges, UUID by, String byName,
                               Instant at) {
        jdbc.update("""
                INSERT INTO payment_deferrals (id, invoice_id, organization_id, facility_id, reason, charges,
                    deferred_by, deferred_by_name, deferred_at)
                VALUES (:id, :invoice, :org, :facility, :reason, :charges, :by, :byName, :at)""",
                new MapSqlParameterSource("id", id).addValue("invoice", invoice.id())
                        .addValue("org", invoice.organizationId()).addValue("facility", invoice.facilityId())
                        .addValue("reason", reason).addValue("charges", charges).addValue("by", by)
                        .addValue("byName", byName).addValue("at", Timestamp.from(at)));
    }

    public List<InvoiceDtos.DeferralView> deferrals(UUID invoiceId) {
        return jdbc.query("SELECT * FROM payment_deferrals WHERE invoice_id = :id ORDER BY deferred_at",
                new MapSqlParameterSource("id", invoiceId), (rs, row) -> new InvoiceDtos.DeferralView(
                        rs.getObject("id", UUID.class), rs.getString("reason"), rs.getInt("charges"),
                        rs.getString("deferred_by_name"), rs.getTimestamp("deferred_at").toInstant()));
    }

    public List<Line> lines(UUID invoiceId) {
        return jdbc.query("SELECT * FROM invoice_lines WHERE invoice_id = :id ORDER BY position",
                new MapSqlParameterSource("id", invoiceId), InvoiceStore::line);
    }

    public void price(UUID lineId, BigDecimal unitPrice, BigDecimal lineTotal, UUID tariffId, String currency) {
        jdbc.update("""
                UPDATE invoice_lines SET unit_price = :unitPrice, line_total = :total, tariff_id = :tariff,
                    currency = :currency, status = 'PRICED'
                WHERE id = :id""",
                new MapSqlParameterSource("id", lineId).addValue("unitPrice", unitPrice).addValue("total", lineTotal)
                        .addValue("tariff", tariffId).addValue("currency", currency));
    }

    /** Totals from the priced lines. The currency is the first priced line's. */
    public void retotal(UUID invoiceId) {
        jdbc.update("""
                UPDATE invoices i SET
                    subtotal = t.total, patient_total = t.total,
                    currency = COALESCE(i.currency, t.currency),
                    version = i.version + 1
                FROM (SELECT COALESCE(SUM(line_total), 0) AS total,
                             (SELECT currency FROM invoice_lines WHERE invoice_id = :id AND status = 'PRICED'
                              ORDER BY position LIMIT 1) AS currency
                      FROM invoice_lines WHERE invoice_id = :id AND status = 'PRICED') t
                WHERE i.id = :id""", new MapSqlParameterSource("id", invoiceId));
    }

    public void issue(UUID id, String number, String status, UUID by, String byName, Instant at) {
        jdbc.update("""
                UPDATE invoices SET invoice_number = :number, status = :status, issued_by = :by,
                    issued_by_name = :byName, issued_at = :at, version = version + 1
                WHERE id = :id AND status = 'OPEN'""",
                new MapSqlParameterSource("id", id).addValue("number", number).addValue("status", status)
                        .addValue("by", by).addValue("byName", byName).addValue("at", Timestamp.from(at)));
    }

    public void paid(UUID id, BigDecimal amount, String status) {
        jdbc.update("""
                UPDATE invoices SET paid_total = paid_total + :amount, status = :status, version = version + 1
                WHERE id = :id""",
                new MapSqlParameterSource("id", id).addValue("amount", amount).addValue("status", status));
    }

    public List<InvoiceSummary> list(UUID organizationId, UUID facilityId, List<String> statuses, UUID patientId,
                                     int limit) {
        MapSqlParameterSource args = new MapSqlParameterSource("org", organizationId).addValue("f", facilityId)
                .addValue("statuses", statuses).addValue("patient", patientId).addValue("limit", limit);
        String patient = patientId == null ? "" : " AND i.patient_id = :patient";
        return jdbc.query("""
                SELECT i.*, (SELECT COUNT(*) FROM invoice_lines l WHERE l.invoice_id = i.id) AS line_count,
                    (SELECT COUNT(*) FROM invoice_lines l WHERE l.invoice_id = i.id AND l.status = 'UNPRICED')
                        AS unpriced
                FROM invoices i
                WHERE i.organization_id = :org AND i.facility_id = :f AND i.status IN (:statuses)%s
                ORDER BY COALESCE(i.issued_at, i.created_at) DESC
                LIMIT :limit""".formatted(patient), args, (rs, n) -> {
            Invoice i = invoice(rs, n);
            return new InvoiceSummary(i.id(), i.invoiceNumber(), i.patientId(), i.encounterId(), i.status(),
                    i.currency(), i.total(), i.paid(), i.outstanding(), rs.getInt("line_count"), rs.getInt("unpriced"),
                    i.createdAt(), i.issuedAt());
        });
    }

    public List<PaymentSummary> payments(UUID invoiceId) {
        return jdbc.query("""
                SELECT * FROM payments WHERE invoice_id = :id AND status = 'SUCCEEDED' ORDER BY paid_at, receipt_number""",
                new MapSqlParameterSource("id", invoiceId), (rs, n) -> new PaymentSummary(
                        rs.getObject("id", UUID.class), rs.getString("receipt_number"),
                        rs.getString("payment_method"), rs.getBigDecimal("amount"), rs.getString("currency"),
                        rs.getString("provider_reference"), rs.getString("taken_by_name"),
                        rs.getTimestamp("paid_at").toInstant()));
    }

    private static Invoice invoice(ResultSet rs, int row) throws SQLException {
        Timestamp issued = rs.getTimestamp("issued_at");
        return new Invoice(rs.getObject("id", UUID.class), rs.getObject("organization_id", UUID.class),
                rs.getObject("facility_id", UUID.class), rs.getObject("patient_id", UUID.class),
                rs.getObject("encounter_id", UUID.class), rs.getString("invoice_number"), rs.getString("status"),
                rs.getString("currency"), rs.getBigDecimal("patient_total"), rs.getBigDecimal("paid_total"),
                rs.getTimestamp("created_at").toInstant(), issued == null ? null : issued.toInstant(),
                rs.getString("issued_by_name"));
    }

    private static Line line(ResultSet rs, int row) throws SQLException {
        Date day = rs.getDate("service_date");
        Timestamp at = rs.getTimestamp("added_at");
        return new Line(rs.getObject("id", UUID.class), rs.getString("service_code"), rs.getString("description"),
                rs.getString("source_type"), rs.getObject("source_id", UUID.class), rs.getBigDecimal("quantity"),
                rs.getBigDecimal("unit_price"), rs.getBigDecimal("line_total"), rs.getString("currency"),
                rs.getString("status"), day == null ? null : day.toLocalDate(),
                rs.getObject("tariff_id", UUID.class), rs.getString("added_by_name"),
                at == null ? null : at.toInstant());
    }
}
