package health.selam.hms.laboratory.collection;

import health.selam.hms.laboratory.collection.CollectionDtos.CollectedRow;
import health.selam.hms.laboratory.collection.CollectionDtos.ProblemView;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class CollectionStore {

    private static final String COLLECTED = """
            SELECT s.id, s.lab_order_id, o.patient_id, o.panel_name, s.sample_type, s.barcode, s.collected_at,
                s.collected_by_name, (SELECT count(*) FROM lab_label_prints p WHERE p.sample_id = s.id) AS prints
            FROM lab_samples s JOIN lab_orders o ON o.id = s.lab_order_id
            WHERE s.organization_id = :org AND s.facility_id = :facility AND s.status = 'COLLECTED' """;

    /** A specimen whose label is being printed, locked so that print numbers do not repeat. */
    public record Labelled(UUID id, UUID patientId, String barcode, String status, String testName,
                           String specimenType, String priority, Instant collectedAt) {}

    private final NamedParameterJdbcTemplate jdbc;

    public CollectionStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Specimens on their way to the laboratory, newest first. */
    public List<CollectedRow> collected(UUID org, UUID facility, int limit) {
        return collected(COLLECTED + "ORDER BY s.collected_at DESC, s.barcode LIMIT " + limit, scope(org, facility));
    }

    public List<CollectedRow> collectedFor(UUID org, UUID facility, Collection<UUID> orderIds) {
        return collected(COLLECTED + "AND s.lab_order_id IN (:ids) ORDER BY s.barcode",
                scope(org, facility).addValue("ids", orderIds));
    }

    private List<CollectedRow> collected(String sql, MapSqlParameterSource params) {
        return jdbc.query(sql, params, (rs, i) -> new CollectedRow(rs.getObject("id", UUID.class),
                rs.getObject("lab_order_id", UUID.class), rs.getObject("patient_id", UUID.class),
                rs.getString("panel_name"), rs.getString("sample_type"), rs.getString("barcode"),
                rs.getTimestamp("collected_at").toInstant(), rs.getString("collected_by_name"), rs.getInt("prints")));
    }

    public void insertProblem(UUID org, UUID facility, UUID orderId, String reason, String note, UUID by,
                              String byName, Instant at) {
        jdbc.update("""
                INSERT INTO lab_collection_problems (id, lab_order_id, organization_id, facility_id, reason, note,
                    recorded_by, recorded_by_name, recorded_at)
                VALUES (:id, :order, :org, :facility, :reason, :note, :by, :byName, :at)""",
                scope(org, facility).addValue("id", UUID.randomUUID()).addValue("order", orderId)
                        .addValue("reason", reason).addValue("note", note).addValue("by", by)
                        .addValue("byName", byName).addValue("at", Timestamp.from(at)));
    }

    /** Problems of each order, oldest first. */
    public Map<UUID, List<ProblemView>> problems(Collection<UUID> orderIds) {
        Map<UUID, List<ProblemView>> out = new HashMap<>();
        if (orderIds.isEmpty()) {
            return out;
        }
        jdbc.query("SELECT * FROM lab_collection_problems WHERE lab_order_id IN (:ids) ORDER BY recorded_at",
                new MapSqlParameterSource("ids", orderIds), rs -> {
                    out.computeIfAbsent(rs.getObject("lab_order_id", UUID.class), k -> new ArrayList<>())
                            .add(new ProblemView(rs.getString("reason"), rs.getString("note"),
                                    rs.getString("recorded_by_name"), rs.getTimestamp("recorded_at").toInstant()));
                });
        return out;
    }

    public List<Labelled> lockForLabels(UUID org, UUID facility, Collection<UUID> sampleIds) {
        return jdbc.query("""
                SELECT s.id, o.patient_id, s.barcode, s.status, o.panel_name, s.sample_type, o.priority, s.collected_at
                FROM lab_samples s JOIN lab_orders o ON o.id = s.lab_order_id
                WHERE s.organization_id = :org AND s.facility_id = :facility AND s.id IN (:ids)
                ORDER BY s.barcode FOR UPDATE OF s""", scope(org, facility).addValue("ids", sampleIds),
                (rs, i) -> new Labelled(rs.getObject("id", UUID.class), rs.getObject("patient_id", UUID.class),
                        rs.getString("barcode"), rs.getString("status"), rs.getString("panel_name"),
                        rs.getString("sample_type"), rs.getString("priority"),
                        rs.getTimestamp("collected_at").toInstant()));
    }

    public int labelsPrinted(UUID sampleId) {
        return jdbc.queryForObject("SELECT count(*) FROM lab_label_prints WHERE sample_id = :id",
                new MapSqlParameterSource("id", sampleId), Integer.class);
    }

    public void insertPrint(UUID org, UUID sampleId, int number, String reason, UUID by, String byName, Instant at) {
        jdbc.update("""
                INSERT INTO lab_label_prints (id, sample_id, organization_id, print_number, reason, printed_by,
                    printed_by_name, printed_at)
                VALUES (:id, :sample, :org, :number, :reason, :by, :byName, :at)""",
                new MapSqlParameterSource("id", UUID.randomUUID()).addValue("sample", sampleId).addValue("org", org)
                        .addValue("number", number).addValue("reason", reason).addValue("by", by)
                        .addValue("byName", byName).addValue("at", Timestamp.from(at)));
    }

    private static MapSqlParameterSource scope(UUID org, UUID facility) {
        return new MapSqlParameterSource("org", org).addValue("facility", facility);
    }
}
