package health.selam.hms.clinical.medicines;

import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/** The pharmacy's formulary as the clinical service knows it. */
@Repository
public class MedicineReferences {

    public record Medicine(UUID medicineId, UUID organizationId, String code, String name, String unitOfIssue,
                           String drugClass, boolean controlled, boolean active, long version) {}

    private final NamedParameterJdbcTemplate jdbc;

    public MedicineReferences(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Keeps the later version of a medicine; an older one arriving late changes nothing. */
    public boolean apply(Medicine m) {
        return jdbc.update("""
                INSERT INTO medicine_reference (medicine_id, organization_id, code, name, unit_of_issue, drug_class,
                    controlled, active, version)
                VALUES (:id, :org, :code, :name, :unit, :class, :controlled, :active, :version)
                ON CONFLICT (medicine_id) DO UPDATE SET code = EXCLUDED.code, name = EXCLUDED.name,
                    unit_of_issue = EXCLUDED.unit_of_issue, drug_class = EXCLUDED.drug_class,
                    controlled = EXCLUDED.controlled, active = EXCLUDED.active, version = EXCLUDED.version,
                    received_at = NOW()
                WHERE medicine_reference.version < EXCLUDED.version""",
                new MapSqlParameterSource("id", m.medicineId()).addValue("org", m.organizationId())
                        .addValue("code", m.code()).addValue("name", m.name()).addValue("unit", m.unitOfIssue())
                        .addValue("class", m.drugClass()).addValue("controlled", m.controlled())
                        .addValue("active", m.active()).addValue("version", m.version())) == 1;
    }

    public Optional<Medicine> byCode(UUID organizationId, String code) {
        return jdbc.query("SELECT * FROM medicine_reference WHERE organization_id = :org AND code = :code",
                new MapSqlParameterSource("org", organizationId).addValue("code", code),
                (rs, i) -> new Medicine(rs.getObject("medicine_id", UUID.class),
                        rs.getObject("organization_id", UUID.class), rs.getString("code"), rs.getString("name"),
                        rs.getString("unit_of_issue"), rs.getString("drug_class"), rs.getBoolean("controlled"),
                        rs.getBoolean("active"), rs.getLong("version"))).stream().findFirst();
    }
}
