package health.selam.hms.radiology.catalogue;

import health.selam.hms.radiology.catalogue.CatalogueDtos.ProcedureRequest;
import health.selam.hms.radiology.catalogue.CatalogueDtos.ProcedureView;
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

/** The organisation's imaging procedures, in SQL. */
@Repository
public class CatalogueStore {

    private final NamedParameterJdbcTemplate jdbc;

    public CatalogueStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<ProcedureView> all(UUID org, boolean activeOnly) {
        return jdbc.query("SELECT * FROM imaging_procedures WHERE organization_id = :org"
                + (activeOnly ? " AND active" : "") + " ORDER BY modality, name",
                new MapSqlParameterSource("org", org), (rs, i) -> view(rs));
    }

    public Optional<ProcedureView> find(UUID org, UUID id) {
        return jdbc.query("SELECT * FROM imaging_procedures WHERE organization_id = :org AND id = :id",
                new MapSqlParameterSource("org", org).addValue("id", id), (rs, i) -> view(rs)).stream().findFirst();
    }

    public Optional<ProcedureView> byCode(UUID org, String code) {
        return jdbc.query("SELECT * FROM imaging_procedures WHERE organization_id = :org AND code = :code",
                new MapSqlParameterSource("org", org).addValue("code", code), (rs, i) -> view(rs)).stream().findFirst();
    }

    /** False when the code is taken. */
    public boolean insert(UUID id, UUID org, ProcedureRequest r, UUID by, Instant at) {
        return jdbc.update("""
                INSERT INTO imaging_procedures (id, organization_id, code, name, modality, body_part, contrast,
                    duration_minutes, preparation, active, version, updated_at, updated_by)
                VALUES (:id, :org, :code, :name, :modality, :body, :contrast, :duration, :prep, :active, 0, :at, :by)
                ON CONFLICT (organization_id, code) DO NOTHING""",
                params(r).addValue("id", id).addValue("org", org).addValue("code", r.code())
                        .addValue("by", by).addValue("at", Timestamp.from(at))) == 1;
    }

    /** False when the procedure has changed since the given version. */
    public boolean update(UUID org, UUID id, ProcedureRequest r, long fromVersion, UUID by, Instant at) {
        return jdbc.update("""
                UPDATE imaging_procedures SET name = :name, modality = :modality, body_part = :body,
                    contrast = :contrast, duration_minutes = :duration, preparation = :prep, active = :active,
                    version = version + 1, updated_at = :at, updated_by = :by
                WHERE organization_id = :org AND id = :id AND version = :version""",
                params(r).addValue("id", id).addValue("org", org).addValue("version", fromVersion)
                        .addValue("by", by).addValue("at", Timestamp.from(at))) == 1;
    }

    private static MapSqlParameterSource params(ProcedureRequest r) {
        return new MapSqlParameterSource("name", r.name().strip()).addValue("modality", r.modality())
                .addValue("body", blankToNull(r.bodyPart())).addValue("contrast", r.contrast())
                .addValue("duration", r.durationMinutes()).addValue("prep", blankToNull(r.preparation()))
                .addValue("active", r.active());
    }

    private static ProcedureView view(ResultSet rs) throws SQLException {
        return new ProcedureView(rs.getObject("id", UUID.class), rs.getString("code"), rs.getString("name"),
                rs.getString("modality"), rs.getString("body_part"), rs.getString("contrast"),
                rs.getInt("duration_minutes"), rs.getString("preparation"), rs.getBoolean("active"),
                rs.getLong("version"), rs.getTimestamp("updated_at").toInstant());
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}
