package health.selam.hms.audit.store;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/**
 * The audit table is partitioned and append only, so it is reached with plain
 * SQL: inserts, and reads that always name the organisation and a time range so
 * PostgreSQL only scans the partitions that range covers.
 */
@Repository
public class AuditStore {

    private static final String EVENT_TYPE = "AuditRecorded";

    private final NamedParameterJdbcTemplate jdbc;

    public AuditStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Stores the row once. Kafka delivers at least once, so the same row can
     * arrive again; the processed event table remembers which have been stored.
     * (The audit table itself cannot use ON CONFLICT, because its no-update rule
     * forbids it.)
     *
     * @return false when this row had already been stored
     */
    @Transactional
    public boolean storeOnce(AuditRecord r) {
        int fresh = jdbc.update("""
                INSERT INTO processed_event (event_id, event_type) VALUES (:id, :type)
                ON CONFLICT (event_id) DO NOTHING""",
                new MapSqlParameterSource("id", r.id()).addValue("type", EVENT_TYPE));
        if (fresh == 0) {
            return false;
        }
        jdbc.update("""
                INSERT INTO audit_events (id, user_id, organization_id, facility_id, action, resource_type,
                    resource_id, purpose, break_glass, source_application, correlation_id, before_value,
                    after_value, occurred_at, outcome)
                VALUES (:id, :userId, :organizationId, :facilityId, :action, :resourceType, :resourceId,
                    :purpose, :breakGlass, :sourceApplication, :correlationId, CAST(:beforeValue AS jsonb),
                    CAST(:afterValue AS jsonb), :occurredAt, :outcome)""",
                new MapSqlParameterSource()
                        .addValue("id", r.id())
                        .addValue("userId", r.userId())
                        .addValue("organizationId", r.organizationId())
                        .addValue("facilityId", r.facilityId())
                        .addValue("action", r.action())
                        .addValue("resourceType", r.resourceType())
                        .addValue("resourceId", r.resourceId())
                        .addValue("purpose", r.purpose())
                        .addValue("breakGlass", r.breakGlass())
                        .addValue("sourceApplication", r.sourceApplication())
                        .addValue("correlationId", r.correlationId())
                        .addValue("beforeValue", r.beforeValue())
                        .addValue("afterValue", r.afterValue())
                        .addValue("occurredAt", Timestamp.from(r.occurredAt()))
                        .addValue("outcome", r.outcome()));
        return true;
    }

    /** What a search may filter on. Null means no filter on that field. */
    public record Query(UUID organizationId, Set<UUID> limitToFacilities, UUID facilityId, UUID userId,
                        String resourceType, String resourceId, String action, String outcome,
                        Boolean breakGlass, Instant from, Instant to) {}

    @Transactional(readOnly = true)
    public List<AuditRecord> search(Query q, int page, int size) {
        Filter f = filter(q);
        f.params.addValue("limit", size).addValue("offset", (long) page * size);
        return jdbc.query("SELECT * FROM audit_events WHERE " + f.where
                + " ORDER BY occurred_at DESC, id LIMIT :limit OFFSET :offset", f.params, ROW);
    }

    @Transactional(readOnly = true)
    public long count(Query q) {
        Filter f = filter(q);
        Long n = jdbc.queryForObject("SELECT count(*) FROM audit_events WHERE " + f.where, f.params, Long.class);
        return n == null ? 0 : n;
    }

    private record Filter(String where, MapSqlParameterSource params) {}

    private static Filter filter(Query q) {
        List<String> clauses = new ArrayList<>();
        MapSqlParameterSource p = new MapSqlParameterSource();
        clauses.add("organization_id = :organizationId");
        p.addValue("organizationId", q.organizationId());
        clauses.add("occurred_at >= :from AND occurred_at < :to");
        p.addValue("from", Timestamp.from(q.from())).addValue("to", Timestamp.from(q.to()));
        if (q.limitToFacilities() != null) {
            if (q.limitToFacilities().isEmpty()) {
                clauses.add("FALSE");
            } else {
                clauses.add("facility_id IN (:allowed)");
                p.addValue("allowed", q.limitToFacilities());
            }
        }
        optional(clauses, p, "facility_id", "facilityId", q.facilityId());
        optional(clauses, p, "user_id", "userId", q.userId());
        optional(clauses, p, "resource_type", "resourceType", q.resourceType());
        optional(clauses, p, "resource_id", "resourceId", q.resourceId());
        optional(clauses, p, "action", "action", q.action());
        optional(clauses, p, "outcome", "outcome", q.outcome());
        optional(clauses, p, "break_glass", "breakGlass", q.breakGlass());
        return new Filter(String.join(" AND ", clauses), p);
    }

    private static void optional(List<String> clauses, MapSqlParameterSource p, String column, String name,
                                 Object value) {
        if (value != null) {
            clauses.add(column + " = :" + name);
            p.addValue(name, value);
        }
    }

    private static final RowMapper<AuditRecord> ROW = AuditStore::map;

    private static AuditRecord map(ResultSet rs, int n) throws SQLException {
        return new AuditRecord(
                rs.getObject("id", UUID.class),
                rs.getObject("user_id", UUID.class),
                rs.getObject("organization_id", UUID.class),
                rs.getObject("facility_id", UUID.class),
                rs.getString("action"),
                rs.getString("resource_type"),
                rs.getString("resource_id"),
                rs.getString("purpose"),
                rs.getBoolean("break_glass"),
                rs.getString("source_application"),
                rs.getString("correlation_id"),
                rs.getString("before_value"),
                rs.getString("after_value"),
                rs.getTimestamp("occurred_at").toInstant(),
                rs.getString("outcome"),
                rs.getTimestamp("received_at").toInstant());
    }
}
