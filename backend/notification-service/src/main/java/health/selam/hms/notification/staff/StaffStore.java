package health.selam.hms.notification.staff;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/** The copy of the staff. An event older than the state held is ignored, so a replay never reinstates anyone. */
@Repository
public class StaffStore {

    private static final RowMapper<Colleague> ROW = (rs, n) -> new Colleague(rs.getObject("user_id", UUID.class),
            rs.getString("full_name"), List.of((String[]) rs.getArray("roles").getArray()),
            Arrays.stream((Object[]) rs.getArray("facility_ids").getArray()).map(o -> (UUID) o).toList(),
            rs.getString("status"));

    private final NamedParameterJdbcTemplate jdbc;

    public StaffStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public boolean apply(UUID organizationId, Colleague c, Instant occurredAt) {
        return jdbc.getJdbcTemplate().execute((java.sql.Connection con) -> {
            try (var ps = con.prepareStatement("""
                    INSERT INTO staff_reference (user_id, organization_id, full_name, roles, facility_ids, status,
                                                 source_occurred_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?)
                    ON CONFLICT (user_id) DO UPDATE SET
                        full_name = EXCLUDED.full_name, roles = EXCLUDED.roles,
                        facility_ids = EXCLUDED.facility_ids, status = EXCLUDED.status,
                        source_occurred_at = EXCLUDED.source_occurred_at, received_at = NOW()
                    WHERE staff_reference.organization_id = EXCLUDED.organization_id
                      AND staff_reference.source_occurred_at <= EXCLUDED.source_occurred_at""")) {
                ps.setObject(1, c.userId());
                ps.setObject(2, organizationId);
                ps.setString(3, c.fullName());
                ps.setArray(4, con.createArrayOf("text", c.roles().toArray()));
                ps.setArray(5, con.createArrayOf("uuid", c.facilityIds().toArray()));
                ps.setString(6, c.status());
                ps.setTimestamp(7, Timestamp.from(occurredAt));
                return ps.executeUpdate() > 0;
            }
        });
    }

    public boolean known(UUID userId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM staff_reference WHERE user_id = :id)",
                new MapSqlParameterSource("id", userId), Boolean.class));
    }

    /** Everyone working at a facility, by name. Accounts that are only a patient's or a guardian's are not staff. */
    public List<Colleague> at(UUID organizationId, UUID facilityId) {
        return jdbc.query("""
                SELECT * FROM staff_reference
                WHERE organization_id = :org AND :facility = ANY (facility_ids)
                  AND status NOT IN ('SUSPENDED', 'CLOSED') AND NOT roles <@ ARRAY['PATIENT', 'GUARDIAN']
                ORDER BY full_name, user_id""",
                new MapSqlParameterSource("org", organizationId).addValue("facility", facilityId), ROW);
    }

    public List<Colleague> named(UUID organizationId, Collection<UUID> ids) {
        return ids.isEmpty() ? List.of() : jdbc.query(
                "SELECT * FROM staff_reference WHERE organization_id = :org AND user_id IN (:ids)",
                new MapSqlParameterSource("org", organizationId).addValue("ids", ids), ROW);
    }
}
