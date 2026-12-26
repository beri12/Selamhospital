package health.selam.hms.clinical.imaging;

import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/** Radiology's catalogue as the clinical service knows it: code, name, modality and whether it is offered. */
@Repository
public class ImagingProcedureReferences {

    public record ImagingProcedure(UUID procedureId, UUID organizationId, String code, String name, String modality,
                                   String contrast, boolean active, long version) {}

    private final NamedParameterJdbcTemplate jdbc;

    public ImagingProcedureReferences(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Keeps the later version of an examination; an older one arriving late changes nothing. */
    public boolean apply(ImagingProcedure p) {
        return jdbc.update("""
                INSERT INTO imaging_procedure_reference (procedure_id, organization_id, code, name, modality, contrast,
                    active, version)
                VALUES (:id, :org, :code, :name, :modality, :contrast, :active, :version)
                ON CONFLICT (procedure_id) DO UPDATE SET code = EXCLUDED.code, name = EXCLUDED.name,
                    modality = EXCLUDED.modality, contrast = EXCLUDED.contrast, active = EXCLUDED.active,
                    version = EXCLUDED.version, received_at = NOW()
                WHERE imaging_procedure_reference.version < EXCLUDED.version""",
                new MapSqlParameterSource("id", p.procedureId()).addValue("org", p.organizationId())
                        .addValue("code", p.code()).addValue("name", p.name()).addValue("modality", p.modality())
                        .addValue("contrast", p.contrast()).addValue("active", p.active())
                        .addValue("version", p.version())) == 1;
    }

    public Optional<ImagingProcedure> byCode(UUID organizationId, String code) {
        return jdbc.query("SELECT * FROM imaging_procedure_reference WHERE organization_id = :org AND code = :code",
                new MapSqlParameterSource("org", organizationId).addValue("code", code),
                (rs, i) -> new ImagingProcedure(rs.getObject("procedure_id", UUID.class),
                        rs.getObject("organization_id", UUID.class), rs.getString("code"), rs.getString("name"),
                        rs.getString("modality"), rs.getString("contrast"), rs.getBoolean("active"),
                        rs.getLong("version"))).stream().findFirst();
    }
}
