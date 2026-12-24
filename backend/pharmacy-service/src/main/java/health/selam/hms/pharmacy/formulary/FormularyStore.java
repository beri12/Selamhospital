package health.selam.hms.pharmacy.formulary;

import health.selam.hms.pharmacy.formulary.FormularyDtos.MedicineRequest;
import health.selam.hms.pharmacy.formulary.FormularyDtos.MedicineView;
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

@Repository
public class FormularyStore {

    private final NamedParameterJdbcTemplate jdbc;

    public FormularyStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** False when the code, or the same medicine, strength and form, is already listed. */
    public boolean insert(UUID id, UUID org, MedicineRequest m, UUID by, Instant at) {
        return jdbc.update("""
                INSERT INTO medicines (id, organization_id, code, generic_name, brand_name, strength, dosage_form,
                    unit_of_issue, drug_class, controlled, status, version, updated_at, updated_by)
                VALUES (:id, :org, :code, :generic, :brand, :strength, :form, :unit, :class, :controlled, :status, 0,
                    :at, :by)
                ON CONFLICT DO NOTHING""", params(id, org, m, by, at)) == 1;
    }

    public boolean update(UUID id, UUID org, MedicineRequest m, long version, UUID by, Instant at) {
        return jdbc.update("""
                UPDATE medicines SET generic_name = :generic, brand_name = :brand, strength = :strength,
                    dosage_form = :form, unit_of_issue = :unit, drug_class = :class, controlled = :controlled,
                    status = :status, version = version + 1, updated_at = :at, updated_by = :by
                WHERE id = :id AND organization_id = :org AND version = :version""",
                params(id, org, m, by, at).addValue("version", version)) == 1;
    }

    public List<MedicineView> all(UUID org, boolean activeOnly) {
        return jdbc.query("SELECT * FROM medicines WHERE organization_id = :org"
                        + (activeOnly ? " AND status = 'ACTIVE'" : "") + " ORDER BY generic_name, strength, dosage_form",
                new MapSqlParameterSource("org", org), (rs, i) -> view(rs));
    }

    public Optional<MedicineView> find(UUID org, UUID id) {
        return jdbc.query("SELECT * FROM medicines WHERE organization_id = :org AND id = :id",
                new MapSqlParameterSource("org", org).addValue("id", id), (rs, i) -> view(rs)).stream().findFirst();
    }

    public Optional<MedicineView> byCode(UUID org, String code) {
        return jdbc.query("SELECT * FROM medicines WHERE organization_id = :org AND code = :code",
                new MapSqlParameterSource("org", org).addValue("code", code), (rs, i) -> view(rs)).stream().findFirst();
    }

    private static MedicineView view(ResultSet rs) throws SQLException {
        return new MedicineView(rs.getObject("id", UUID.class), rs.getString("code"), rs.getString("generic_name"),
                rs.getString("brand_name"), rs.getString("strength"), rs.getString("dosage_form"),
                rs.getString("unit_of_issue"), rs.getString("drug_class"), rs.getBoolean("controlled"),
                "ACTIVE".equals(rs.getString("status")), rs.getLong("version"));
    }

    private static MapSqlParameterSource params(UUID id, UUID org, MedicineRequest m, UUID by, Instant at) {
        return new MapSqlParameterSource("id", id).addValue("org", org).addValue("code", m.code())
                .addValue("generic", m.genericName().strip()).addValue("brand", blankToNull(m.brandName()))
                .addValue("strength", m.strength().strip()).addValue("form", m.dosageForm().strip())
                .addValue("unit", m.unitOfIssue().strip().toUpperCase()).addValue("class", blankToNull(m.drugClass()))
                .addValue("controlled", m.controlled()).addValue("status", m.active() ? "ACTIVE" : "INACTIVE")
                .addValue("at", Timestamp.from(at)).addValue("by", by);
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}
