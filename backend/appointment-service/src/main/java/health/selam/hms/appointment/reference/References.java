package health.selam.hms.appointment.reference;

import java.sql.Array;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * The department and staff copies. Each upsert keeps the newer state: an
 * event older than the one already applied is ignored, so a replay never
 * reopens a closed clinic or reinstates a suspended doctor.
 */
@Repository
public class References {

    private static final RowMapper<DepartmentReference> DEPARTMENT = (rs, n) -> new DepartmentReference(
            rs.getObject("department_id", UUID.class), rs.getObject("organization_id", UUID.class),
            rs.getObject("facility_id", UUID.class), rs.getString("code"), rs.getString("name"),
            rs.getString("type"), rs.getString("status"));

    private static final RowMapper<StaffReference> STAFF = (rs, n) -> new StaffReference(
            rs.getObject("user_id", UUID.class), rs.getObject("organization_id", UUID.class),
            rs.getString("full_name"), List.of((String[]) array(rs.getArray("roles"))),
            Arrays.stream((Object[]) array(rs.getArray("facility_ids"))).map(o -> (UUID) o).toList(),
            rs.getString("status"));

    private final NamedParameterJdbcTemplate jdbc;

    public References(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public boolean apply(DepartmentReference d, Instant occurredAt) {
        return jdbc.update("""
                INSERT INTO department_reference (department_id, organization_id, facility_id, code, name, type,
                                                  status, source_occurred_at)
                VALUES (:id, :org, :facility, :code, :name, :type, :status, :at)
                ON CONFLICT (department_id) DO UPDATE SET
                    facility_id = EXCLUDED.facility_id, code = EXCLUDED.code, name = EXCLUDED.name,
                    type = EXCLUDED.type, status = EXCLUDED.status,
                    source_occurred_at = EXCLUDED.source_occurred_at, received_at = NOW()
                WHERE department_reference.organization_id = EXCLUDED.organization_id
                  AND department_reference.source_occurred_at <= EXCLUDED.source_occurred_at""",
                new MapSqlParameterSource("id", d.departmentId()).addValue("org", d.organizationId())
                        .addValue("facility", d.facilityId()).addValue("code", d.code()).addValue("name", d.name())
                        .addValue("type", d.type()).addValue("status", d.status())
                        .addValue("at", Timestamp.from(occurredAt))) > 0;
    }

    public boolean apply(StaffReference s, Instant occurredAt) {
        return jdbc.getJdbcTemplate().execute((java.sql.Connection c) -> {
            try (var ps = c.prepareStatement("""
                    INSERT INTO staff_reference (user_id, organization_id, full_name, roles, facility_ids, status,
                                                 source_occurred_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?)
                    ON CONFLICT (user_id) DO UPDATE SET
                        full_name = EXCLUDED.full_name, roles = EXCLUDED.roles,
                        facility_ids = EXCLUDED.facility_ids, status = EXCLUDED.status,
                        source_occurred_at = EXCLUDED.source_occurred_at, received_at = NOW()
                    WHERE staff_reference.organization_id = EXCLUDED.organization_id
                      AND staff_reference.source_occurred_at <= EXCLUDED.source_occurred_at""")) {
                ps.setObject(1, s.userId());
                ps.setObject(2, s.organizationId());
                ps.setString(3, s.fullName());
                ps.setArray(4, c.createArrayOf("text", s.roles().toArray()));
                ps.setArray(5, c.createArrayOf("uuid", s.facilityIds().toArray()));
                ps.setString(6, s.status());
                ps.setTimestamp(7, Timestamp.from(occurredAt));
                return ps.executeUpdate() > 0;
            }
        });
    }

    public Optional<DepartmentReference> department(UUID organizationId, UUID departmentId) {
        return jdbc.query("SELECT * FROM department_reference WHERE department_id = :id AND organization_id = :org",
                new MapSqlParameterSource("id", departmentId).addValue("org", organizationId), DEPARTMENT)
                .stream().findFirst();
    }

    /** The open clinics of a facility, by name. */
    public List<DepartmentReference> clinics(UUID organizationId, UUID facilityId) {
        return jdbc.query("""
                SELECT * FROM department_reference
                WHERE organization_id = :org AND facility_id = :facility AND status = 'ACTIVE' AND type = 'CLINICAL'
                ORDER BY name""",
                new MapSqlParameterSource("org", organizationId).addValue("facility", facilityId), DEPARTMENT);
    }

    public Optional<StaffReference> staff(UUID organizationId, UUID userId) {
        return jdbc.query("SELECT * FROM staff_reference WHERE user_id = :id AND organization_id = :org",
                new MapSqlParameterSource("id", userId).addValue("org", organizationId), STAFF).stream().findFirst();
    }

    /** Doctors who can be booked at a facility, by name. */
    public List<StaffReference> doctorsAt(UUID organizationId, UUID facilityId) {
        return jdbc.query("""
                SELECT * FROM staff_reference
                WHERE organization_id = :org AND :facility = ANY (facility_ids) AND 'DOCTOR' = ANY (roles)
                  AND status NOT IN ('SUSPENDED', 'CLOSED')
                ORDER BY full_name""",
                new MapSqlParameterSource("org", organizationId).addValue("facility", facilityId), STAFF);
    }

    private static Object array(Array a) throws SQLException {
        return a == null ? new Object[0] : a.getArray();
    }
}
