package health.selam.hms.common.facility;

import health.selam.hms.common.error.ConflictException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/** Reads and keeps the facility_reference table. */
@Repository
@ConditionalOnProperty(prefix = "selam.facilities", name = "reference", havingValue = "true")
public class FacilityReferences {

    private static final RowMapper<FacilityReference> ROW = (rs, n) -> new FacilityReference(
            rs.getObject("facility_id", UUID.class), rs.getObject("organization_id", UUID.class),
            rs.getObject("parent_id", UUID.class), rs.getString("code"), rs.getString("name"),
            rs.getString("type"), rs.getString("status"), rs.getString("time_zone"));

    private final NamedParameterJdbcTemplate jdbc;

    public FacilityReferences(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Stores the facility's state unless a newer event has already been
     * stored. Events of one facility arrive in order, but a replay or a
     * re-published event may bring an older state back.
     *
     * @return false when the stored state was newer and was kept
     */
    public boolean apply(FacilityReference f, Instant occurredAt) {
        return jdbc.update("""
                INSERT INTO facility_reference (facility_id, organization_id, parent_id, code, name, type, status,
                                                time_zone, source_occurred_at)
                VALUES (:id, :org, :parent, :code, :name, :type, :status, :zone, :at)
                ON CONFLICT (facility_id) DO UPDATE SET
                    parent_id = EXCLUDED.parent_id, code = EXCLUDED.code, name = EXCLUDED.name,
                    type = EXCLUDED.type, status = EXCLUDED.status,
                    time_zone = COALESCE(EXCLUDED.time_zone, facility_reference.time_zone),
                    source_occurred_at = EXCLUDED.source_occurred_at, received_at = NOW()
                WHERE facility_reference.organization_id = EXCLUDED.organization_id
                  AND facility_reference.source_occurred_at <= EXCLUDED.source_occurred_at""",
                new MapSqlParameterSource()
                        .addValue("id", f.facilityId()).addValue("org", f.organizationId())
                        .addValue("parent", f.parentId()).addValue("code", f.code()).addValue("name", f.name())
                        .addValue("type", f.type()).addValue("status", f.status()).addValue("zone", f.timeZone())
                        .addValue("at", Timestamp.from(occurredAt))) > 0;
    }

    public Optional<FacilityReference> find(UUID organizationId, UUID facilityId) {
        return jdbc.query("SELECT * FROM facility_reference WHERE facility_id = :id AND organization_id = :org",
                new MapSqlParameterSource("id", facilityId).addValue("org", organizationId), ROW).stream().findFirst();
    }

    public Optional<FacilityReference> findByCode(UUID organizationId, String code) {
        return jdbc.query("SELECT * FROM facility_reference WHERE organization_id = :org AND code = :code",
                new MapSqlParameterSource("org", organizationId).addValue("code", code), ROW).stream().findFirst();
    }

    /**
     * Of these facilities, the ones known to be closed. A facility not known
     * here is not in the answer.
     */
    public Set<UUID> closedAmong(UUID organizationId, Collection<UUID> facilityIds) {
        if (facilityIds.isEmpty()) {
            return Set.of();
        }
        return new HashSet<>(jdbc.queryForList("""
                SELECT facility_id FROM facility_reference
                WHERE organization_id = :org AND facility_id IN (:ids) AND status <> 'ACTIVE'""",
                new MapSqlParameterSource("org", organizationId).addValue("ids", facilityIds), UUID.class));
    }

    /**
     * A facility something new is about to happen at: it must be one the
     * organisation service has told us about, in the caller's organisation,
     * and open.
     *
     * @param refused what cannot be done at a closed facility, as a sentence,
     *                such as "Patients cannot be registered there."
     */
    public FacilityReference requireOpen(UUID organizationId, UUID facilityId, String refused) {
        FacilityReference f = find(organizationId, facilityId).orElseThrow(() -> new ConflictException(
                "FACILITY_NOT_KNOWN", "This facility is not known here yet. If it was set up in the last few "
                        + "minutes, try again shortly; otherwise ask an administrator to check it."));
        if (!f.active()) {
            throw new ConflictException("FACILITY_INACTIVE", f.name() + " is closed. " + refused);
        }
        return f;
    }
}
