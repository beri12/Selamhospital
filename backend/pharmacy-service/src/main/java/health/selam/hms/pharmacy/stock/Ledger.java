package health.selam.hms.pharmacy.stock;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Every change to stock is a movement, and every change to a controlled
 * medicine also a line in the controlled register with the balance before and
 * after. The database refuses changes to either once written.
 */
@Repository
public class Ledger {

    public record Entry(UUID org, UUID facility, UUID medicineId, boolean controlled, UUID batchId, String type,
                        BigDecimal change, String reason, String referenceType, UUID referenceId, UUID by,
                        String byName, UUID witness, Instant at) {}

    private final NamedParameterJdbcTemplate jdbc;

    public Ledger(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** The medicine's total at the facility, read under the stock row locks the caller holds. */
    public BigDecimal balance(UUID facility, UUID medicineId) {
        return jdbc.queryForObject("""
                SELECT COALESCE(SUM(s.quantity_available), 0) FROM pharmacy_stocks s
                JOIN medicine_batches b ON b.id = s.medicine_batch_id
                WHERE s.facility_id = :f AND b.medicine_id = :m""",
                new MapSqlParameterSource("f", facility).addValue("m", medicineId), BigDecimal.class);
    }

    /**
     * Writes the movement. For a controlled medicine, {@code balanceBefore} is
     * the facility total before the change, and a register line is written.
     */
    public void record(Entry e, BigDecimal balanceBefore) {
        jdbc.update("""
                INSERT INTO stock_movements (id, organization_id, facility_id, medicine_batch_id, movement_type, quantity,
                    reason, reference_type, reference_id, performed_by, performed_by_name, created_at)
                VALUES (:id, :org, :f, :batch, :type, :q, :reason, :refType, :ref, :by, :byName, :at)""",
                new MapSqlParameterSource("id", UUID.randomUUID()).addValue("org", e.org()).addValue("f", e.facility())
                        .addValue("batch", e.batchId()).addValue("type", e.type()).addValue("q", e.change())
                        .addValue("reason", e.reason()).addValue("refType", e.referenceType())
                        .addValue("ref", e.referenceId()).addValue("by", e.by()).addValue("byName", e.byName())
                        .addValue("at", Timestamp.from(e.at())));
        if (e.controlled()) {
            jdbc.update("""
                    INSERT INTO controlled_register (id, organization_id, facility_id, medicine_id, medicine_batch_id,
                        movement_type, balance_before, change, balance_after, reference_id, recorded_by, witnessed_by,
                        recorded_at)
                    VALUES (:id, :org, :f, :m, :batch, :type, :before, :change, :after, :ref, :by, :witness, :at)""",
                    new MapSqlParameterSource("id", UUID.randomUUID()).addValue("org", e.org())
                            .addValue("f", e.facility()).addValue("m", e.medicineId()).addValue("batch", e.batchId())
                            .addValue("type", e.type()).addValue("before", balanceBefore)
                            .addValue("change", e.change()).addValue("after", balanceBefore.add(e.change()))
                            .addValue("ref", e.referenceId()).addValue("by", e.by()).addValue("witness", e.witness())
                            .addValue("at", Timestamp.from(e.at())));
        }
    }
}
