package health.selam.hms.pharmacy.stock;

import health.selam.hms.pharmacy.PharmacyRules.Lot;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class StockStore {

    public record Batch(UUID id, UUID medicineId, String batchNumber, LocalDate expiry, String status) {}

    public record StockRow(UUID id, UUID facilityId, UUID batchId, UUID medicineId, boolean controlled,
                           BigDecimal available) {}

    private final NamedParameterJdbcTemplate jdbc;

    public StockStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<Batch> batch(UUID medicineId, String batchNumber) {
        return jdbc.query("SELECT * FROM medicine_batches WHERE medicine_id = :m AND batch_number = :n",
                new MapSqlParameterSource("m", medicineId).addValue("n", batchNumber), (rs, i) -> batch(rs))
                .stream().findFirst();
    }

    public Optional<Batch> batchById(UUID org, UUID id) {
        return jdbc.query("SELECT * FROM medicine_batches WHERE organization_id = :org AND id = :id FOR UPDATE",
                new MapSqlParameterSource("org", org).addValue("id", id), (rs, i) -> batch(rs)).stream().findFirst();
    }

    /** Creates the batch unless it exists; either way returns it. */
    public Batch ensureBatch(UUID org, UUID medicineId, String batchNumber, LocalDate expiry, BigDecimal unitCost) {
        jdbc.update("""
                INSERT INTO medicine_batches (id, medicine_id, organization_id, batch_number, expiry_date, purchase_price,
                    status)
                VALUES (:id, :m, :org, :n, :expiry, :cost, 'ACTIVE')
                ON CONFLICT (medicine_id, batch_number) DO NOTHING""",
                new MapSqlParameterSource("id", UUID.randomUUID()).addValue("m", medicineId).addValue("org", org)
                        .addValue("n", batchNumber).addValue("expiry", expiry).addValue("cost", unitCost));
        return batch(medicineId, batchNumber).orElseThrow();
    }

    public void recall(UUID id, UUID by, String reason, Instant at) {
        jdbc.update("""
                UPDATE medicine_batches SET status = 'RECALLED', recalled_at = :at, recalled_by = :by,
                    recall_reason = :reason WHERE id = :id""",
                new MapSqlParameterSource("id", id).addValue("by", by).addValue("reason", reason)
                        .addValue("at", Timestamp.from(at)));
    }

    /** The facility's stock row for a batch, made at zero if new, and locked. */
    public StockRow lockForBatch(UUID facility, UUID batchId) {
        jdbc.update("""
                INSERT INTO pharmacy_stocks (id, facility_id, warehouse_id, medicine_batch_id, quantity_available)
                VALUES (:id, :f, :f, :b, 0) ON CONFLICT (facility_id, warehouse_id, medicine_batch_id) DO NOTHING""",
                new MapSqlParameterSource("id", UUID.randomUUID()).addValue("f", facility).addValue("b", batchId));
        return rows("s.facility_id = :f AND s.medicine_batch_id = :b",
                new MapSqlParameterSource("f", facility).addValue("b", batchId)).get(0);
    }

    public Optional<StockRow> lock(UUID facility, UUID stockId) {
        return rows("s.facility_id = :f AND s.id = :id", new MapSqlParameterSource("f", facility).addValue("id", stockId))
                .stream().findFirst();
    }

    /** Every batch of a medicine at the facility, locked, as the dispensing rule reads them. */
    public List<Lot> lockLots(UUID facility, UUID medicineId) {
        return jdbc.query("""
                SELECT s.id AS stock_id, b.id AS batch_id, b.batch_number, b.expiry_date, b.status,
                    s.quantity_available, s.quantity_reserved
                FROM pharmacy_stocks s JOIN medicine_batches b ON b.id = s.medicine_batch_id
                WHERE s.facility_id = :f AND b.medicine_id = :m ORDER BY s.id FOR UPDATE OF s""",
                new MapSqlParameterSource("f", facility).addValue("m", medicineId),
                (rs, i) -> new Lot(rs.getObject("stock_id", UUID.class), rs.getObject("batch_id", UUID.class),
                        rs.getString("batch_number"), rs.getObject("expiry_date", LocalDate.class), rs.getString("status"),
                        rs.getBigDecimal("quantity_available"), rs.getBigDecimal("quantity_reserved")));
    }

    /** Unlocked, for showing what would be dispensed. */
    public List<Lot> lots(UUID facility, UUID medicineId) {
        return jdbc.query("""
                SELECT s.id AS stock_id, b.id AS batch_id, b.batch_number, b.expiry_date, b.status,
                    s.quantity_available, s.quantity_reserved
                FROM pharmacy_stocks s JOIN medicine_batches b ON b.id = s.medicine_batch_id
                WHERE s.facility_id = :f AND b.medicine_id = :m""",
                new MapSqlParameterSource("f", facility).addValue("m", medicineId),
                (rs, i) -> new Lot(rs.getObject("stock_id", UUID.class), rs.getObject("batch_id", UUID.class),
                        rs.getString("batch_number"), rs.getObject("expiry_date", LocalDate.class), rs.getString("status"),
                        rs.getBigDecimal("quantity_available"), rs.getBigDecimal("quantity_reserved")));
    }

    public void change(UUID stockId, BigDecimal delta, Instant at) {
        jdbc.update("UPDATE pharmacy_stocks SET quantity_available = quantity_available + :d, updated_at = :at, "
                        + "version = version + 1 WHERE id = :id",
                new MapSqlParameterSource("id", stockId).addValue("d", delta).addValue("at", Timestamp.from(at)));
    }

    public record LevelRow(UUID stockId, UUID medicineId, String code, String name, String unit, boolean controlled,
                           UUID batchId, String batchNumber, LocalDate expiry, String status, BigDecimal available) {}

    public List<LevelRow> levels(UUID org, UUID facility, UUID medicineId) {
        MapSqlParameterSource params = new MapSqlParameterSource("org", org).addValue("f", facility);
        String filter = "";
        if (medicineId != null) {
            filter = " AND m.id = :m";
            params.addValue("m", medicineId);
        }
        return jdbc.query("""
                SELECT s.id AS stock_id, m.id AS medicine_id, m.code, m.generic_name || ' ' || m.strength || ' '
                    || lower(m.dosage_form) AS name, m.unit_of_issue, m.controlled, b.id AS batch_id, b.batch_number,
                    b.expiry_date, b.status, s.quantity_available
                FROM pharmacy_stocks s JOIN medicine_batches b ON b.id = s.medicine_batch_id
                JOIN medicines m ON m.id = b.medicine_id
                WHERE m.organization_id = :org AND s.facility_id = :f AND s.quantity_available > 0""" + filter + """

                ORDER BY m.generic_name, m.strength, b.expiry_date""", params,
                (rs, i) -> new LevelRow(rs.getObject("stock_id", UUID.class), rs.getObject("medicine_id", UUID.class),
                        rs.getString("code"), rs.getString("name"), rs.getString("unit_of_issue"),
                        rs.getBoolean("controlled"), rs.getObject("batch_id", UUID.class), rs.getString("batch_number"),
                        rs.getObject("expiry_date", LocalDate.class), rs.getString("status"),
                        rs.getBigDecimal("quantity_available")));
    }

    private List<StockRow> rows(String where, MapSqlParameterSource params) {
        return jdbc.query("""
                SELECT s.id, s.facility_id, s.medicine_batch_id, b.medicine_id, m.controlled, s.quantity_available
                FROM pharmacy_stocks s JOIN medicine_batches b ON b.id = s.medicine_batch_id
                JOIN medicines m ON m.id = b.medicine_id WHERE \
                """ + where + " FOR UPDATE OF s", params,
                (rs, i) -> new StockRow(rs.getObject("id", UUID.class), rs.getObject("facility_id", UUID.class),
                        rs.getObject("medicine_batch_id", UUID.class), rs.getObject("medicine_id", UUID.class),
                        rs.getBoolean("controlled"), rs.getBigDecimal("quantity_available")));
    }

    private static Batch batch(ResultSet rs) throws SQLException {
        return new Batch(rs.getObject("id", UUID.class), rs.getObject("medicine_id", UUID.class),
                rs.getString("batch_number"), rs.getObject("expiry_date", LocalDate.class), rs.getString("status"));
    }
}
