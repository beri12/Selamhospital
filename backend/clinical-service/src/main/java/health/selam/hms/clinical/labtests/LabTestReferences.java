package health.selam.hms.clinical.labtests;

import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/** The laboratory's catalogue as the clinical service knows it: code, name and whether it is offered. */
@Repository
public class LabTestReferences {

    public record LabTest(UUID testId, UUID organizationId, String code, String name, String specimenType,
                          boolean active, long version) {}

    private final NamedParameterJdbcTemplate jdbc;

    public LabTestReferences(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Keeps the later version of a test; an older one arriving late changes nothing. */
    public boolean apply(LabTest t) {
        return jdbc.update("""
                INSERT INTO lab_test_reference (test_id, organization_id, code, name, specimen_type, active, version)
                VALUES (:id, :org, :code, :name, :specimen, :active, :version)
                ON CONFLICT (test_id) DO UPDATE SET code = EXCLUDED.code, name = EXCLUDED.name,
                    specimen_type = EXCLUDED.specimen_type, active = EXCLUDED.active, version = EXCLUDED.version,
                    received_at = NOW()
                WHERE lab_test_reference.version < EXCLUDED.version""",
                new MapSqlParameterSource("id", t.testId()).addValue("org", t.organizationId())
                        .addValue("code", t.code()).addValue("name", t.name())
                        .addValue("specimen", t.specimenType()).addValue("active", t.active())
                        .addValue("version", t.version())) == 1;
    }

    public Optional<LabTest> byCode(UUID organizationId, String code) {
        return jdbc.query("SELECT * FROM lab_test_reference WHERE organization_id = :org AND code = :code",
                new MapSqlParameterSource("org", organizationId).addValue("code", code),
                (rs, i) -> new LabTest(rs.getObject("test_id", UUID.class), rs.getObject("organization_id", UUID.class),
                        rs.getString("code"), rs.getString("name"), rs.getString("specimen_type"),
                        rs.getBoolean("active"), rs.getLong("version"))).stream().findFirst();
    }
}
