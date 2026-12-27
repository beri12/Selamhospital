package health.selam.hms.laboratory.catalogue;

import health.selam.hms.laboratory.LabRules;
import health.selam.hms.laboratory.catalogue.CatalogueDtos.AnalyteRequest;
import health.selam.hms.laboratory.catalogue.CatalogueDtos.AnalyteView;
import health.selam.hms.laboratory.catalogue.CatalogueDtos.RangeRequest;
import health.selam.hms.laboratory.catalogue.CatalogueDtos.RangeView;
import health.selam.hms.laboratory.catalogue.CatalogueDtos.TestRequest;
import health.selam.hms.laboratory.catalogue.CatalogueDtos.TestView;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class CatalogueStore {

    private final NamedParameterJdbcTemplate jdbc;

    public CatalogueStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** False if the organisation already has a test with this code. */
    public boolean insert(UUID id, UUID organizationId, TestRequest t, UUID by, Instant at) {
        int rows = jdbc.update("""
                INSERT INTO lab_test_catalog (id, organization_id, code, name, specimen_type, department,
                    turnaround_minutes, active, version, updated_at, updated_by, description, container,
                    collection_instructions, method, loinc_code)
                VALUES (:id, :org, :code, :name, :specimen, :department, :turnaround, :active, 0, :at, :by,
                    :description, :container, :collection, :method, :loinc)
                ON CONFLICT DO NOTHING""", test(id, organizationId, t, by, at));
        if (rows == 1) {
            insertAnalytes(id, organizationId, t.analytes());
            index(id, organizationId, t.synonyms());
        }
        return rows == 1;
    }

    /** False if the test changed since {@code version}. Analytes and ranges are replaced whole. */
    public boolean update(UUID id, UUID organizationId, TestRequest t, long version, UUID by, Instant at) {
        int rows = jdbc.update("""
                UPDATE lab_test_catalog SET name = :name, specimen_type = :specimen, department = :department,
                    turnaround_minutes = :turnaround, active = :active, version = version + 1,
                    updated_at = :at, updated_by = :by, description = :description, container = :container,
                    collection_instructions = :collection, method = :method, loinc_code = :loinc
                WHERE id = :id AND organization_id = :org AND version = :version""",
                test(id, organizationId, t, by, at).addValue("version", version));
        if (rows == 1) {
            jdbc.update("DELETE FROM lab_analytes WHERE test_id = :id", new MapSqlParameterSource("id", id));
            insertAnalytes(id, organizationId, t.analytes());
            index(id, organizationId, t.synonyms());
        }
        return rows == 1;
    }

    private void index(UUID testId, UUID organizationId, List<String> synonyms) {
        MapSqlParameterSource test = new MapSqlParameterSource("id", testId);
        jdbc.update("DELETE FROM lab_test_terms WHERE test_id = :id AND kind = 'SYNONYM'", test);
        int position = 0;
        for (String s : synonyms == null ? List.<String>of() : synonyms) {
            jdbc.update("INSERT INTO lab_test_terms (test_id, organization_id, kind, position, label) "
                            + "VALUES (:id, :org, 'SYNONYM', :position, :label)",
                    new MapSqlParameterSource("id", testId).addValue("org", organizationId)
                            .addValue("position", position++).addValue("label", s.strip()));
        }
        jdbc.query("SELECT lab_index_test(:id)", test, rs -> { });
    }

    private void insertAnalytes(UUID testId, UUID organizationId, List<AnalyteRequest> analytes) {
        int position = 0;
        for (AnalyteRequest a : analytes) {
            UUID analyteId = UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO lab_analytes (id, test_id, organization_id, code, name, result_type, unit, decimals,
                        position, loinc_code)
                    VALUES (:id, :test, :org, :code, :name, :type, :unit, :decimals, :position, :loinc)""",
                    new MapSqlParameterSource("id", analyteId).addValue("test", testId).addValue("org", organizationId)
                            .addValue("code", a.code()).addValue("name", a.name().strip())
                            .addValue("type", a.resultType()).addValue("unit", blankToNull(a.unit()))
                            .addValue("decimals", a.decimals()).addValue("position", position++)
                            .addValue("loinc", blankToNull(a.loincCode())));
            for (RangeRequest r : a.ranges() == null ? List.<RangeRequest>of() : a.ranges()) {
                jdbc.update("""
                        INSERT INTO lab_reference_ranges (id, analyte_id, organization_id, analyte_code, sex,
                            age_low_years, age_high_years, reference_low, reference_high, panic_low, panic_high, unit)
                        VALUES (:id, :analyte, :org, :code, :sex, :from, :to, :low, :high, :clow, :chigh, :unit)""",
                        new MapSqlParameterSource("id", UUID.randomUUID()).addValue("analyte", analyteId)
                                .addValue("org", organizationId).addValue("code", a.code()).addValue("sex", r.sex())
                                .addValue("from", r.ageFromYears()).addValue("to", r.ageToYears())
                                .addValue("low", r.low()).addValue("high", r.high())
                                .addValue("clow", r.criticalLow()).addValue("chigh", r.criticalHigh())
                                .addValue("unit", blankToNull(a.unit())));
            }
        }
    }

    public List<TestView> all(UUID organizationId, boolean activeOnly) {
        return load("t.organization_id = :org" + (activeOnly ? " AND t.active" : ""),
                new MapSqlParameterSource("org", organizationId));
    }

    public Set<String> codes(UUID organizationId) {
        return new HashSet<>(jdbc.queryForList("SELECT code FROM lab_test_catalog WHERE organization_id = :org",
                new MapSqlParameterSource("org", organizationId), String.class));
    }

    public Optional<TestView> find(UUID organizationId, UUID id) {
        return load("t.organization_id = :org AND t.id = :id",
                new MapSqlParameterSource("org", organizationId).addValue("id", id)).stream().findFirst();
    }

    public Optional<TestView> byCode(UUID organizationId, String code) {
        return load("t.organization_id = :org AND t.code = :code",
                new MapSqlParameterSource("org", organizationId).addValue("code", code)).stream().findFirst();
    }

    /** What a specimen is collected in, and how. */
    public record Collecting(String container, String instructions) {
        public static final Collecting UNKNOWN = new Collecting(null, null);
    }

    public Map<UUID, Collecting> collecting(List<UUID> testIds) {
        Map<UUID, Collecting> found = new HashMap<>();
        if (!testIds.isEmpty()) {
            jdbc.query("SELECT id, container, collection_instructions FROM lab_test_catalog WHERE id IN (:ids)",
                    new MapSqlParameterSource("ids", testIds), rs -> {
                        found.put(rs.getObject("id", UUID.class),
                                new Collecting(rs.getString("container"), rs.getString("collection_instructions")));
                    });
        }
        return found;
    }

    /** The ranges of one analyte of a test, as the rules read them. */
    public List<LabRules.Range> ranges(UUID testId, String analyteCode) {
        return jdbc.query("""
                SELECT r.* FROM lab_reference_ranges r JOIN lab_analytes a ON a.id = r.analyte_id
                WHERE a.test_id = :test AND a.code = :code""",
                new MapSqlParameterSource("test", testId).addValue("code", analyteCode), (rs, i) -> range(rs));
    }

    private List<TestView> load(String where, MapSqlParameterSource params) {
        Map<UUID, TestView> tests = new LinkedHashMap<>();
        jdbc.query("SELECT t.* FROM lab_test_catalog t WHERE " + where + " ORDER BY t.department, t.name", params, rs -> {
            UUID id = rs.getObject("id", UUID.class);
            tests.put(id, new TestView(id, rs.getString("code"), rs.getString("name"), rs.getString("specimen_type"),
                    rs.getString("department"), rs.getInt("turnaround_minutes"), rs.getBoolean("active"),
                    rs.getLong("version"), new ArrayList<>(), rs.getString("description"), rs.getString("container"),
                    rs.getString("collection_instructions"), rs.getString("method"), rs.getString("loinc_code"),
                    new ArrayList<>()));
        });
        if (tests.isEmpty()) {
            return List.of();
        }
        jdbc.query("SELECT test_id, label FROM lab_test_terms WHERE test_id IN (:ids) AND kind = 'SYNONYM' ORDER BY position",
                new MapSqlParameterSource("ids", tests.keySet()),
                rs -> { tests.get(rs.getObject("test_id", UUID.class)).synonyms().add(rs.getString("label")); });
        Map<UUID, AnalyteView> analytes = new LinkedHashMap<>();
        jdbc.query("SELECT * FROM lab_analytes WHERE test_id IN (:ids) ORDER BY test_id, position",
                new MapSqlParameterSource("ids", tests.keySet()), rs -> {
                    AnalyteView a = new AnalyteView(rs.getString("code"), rs.getString("name"),
                            rs.getString("result_type"), rs.getString("unit"),
                            (Integer) rs.getObject("decimals"), new ArrayList<>(),
                            rs.getString("loinc_code"));
                    analytes.put(rs.getObject("id", UUID.class), a);
                    tests.get(rs.getObject("test_id", UUID.class)).analytes().add(a);
                });
        if (!analytes.isEmpty()) {
            jdbc.query("""
                    SELECT * FROM lab_reference_ranges WHERE analyte_id IN (:ids)
                    ORDER BY sex NULLS FIRST, age_low_years NULLS FIRST""",
                    new MapSqlParameterSource("ids", analytes.keySet()), rs -> {
                        LabRules.Range r = range(rs);
                        analytes.get(rs.getObject("analyte_id", UUID.class)).ranges().add(new RangeView(r.sex(),
                                r.ageFromYears(), r.ageToYears(), r.low(), r.high(), r.criticalLow(), r.criticalHigh(),
                                r.label()));
                    });
        }
        return new ArrayList<>(tests.values());
    }

    private static LabRules.Range range(ResultSet rs) throws SQLException {
        return new LabRules.Range(rs.getString("sex"), (Integer) rs.getObject("age_low_years"),
                (Integer) rs.getObject("age_high_years"), plain(rs.getBigDecimal("reference_low")),
                plain(rs.getBigDecimal("reference_high")), plain(rs.getBigDecimal("panic_low")),
                plain(rs.getBigDecimal("panic_high")));
    }

    static BigDecimal plain(BigDecimal value) {
        if (value == null) {
            return null;
        }
        BigDecimal stripped = value.stripTrailingZeros();
        return stripped.scale() < 0 ? stripped.setScale(0) : stripped;
    }

    private static MapSqlParameterSource test(UUID id, UUID organizationId, TestRequest t, UUID by, Instant at) {
        return new MapSqlParameterSource("id", id).addValue("org", organizationId).addValue("code", t.code())
                .addValue("name", t.name().strip()).addValue("specimen", t.specimenType().strip())
                .addValue("department", t.department().strip()).addValue("turnaround", t.turnaroundMinutes())
                .addValue("active", t.active())
                .addValue("description", blankToNull(t.description())).addValue("container", blankToNull(t.container()))
                .addValue("collection", blankToNull(t.collectionInstructions()))
                .addValue("method", blankToNull(t.method())).addValue("loinc", blankToNull(t.loincCode()))
                .addValue("at", Timestamp.from(at)).addValue("by", by);
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}
