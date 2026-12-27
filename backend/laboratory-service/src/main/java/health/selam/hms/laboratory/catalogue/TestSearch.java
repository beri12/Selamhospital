package health.selam.hms.laboratory.catalogue;

import health.selam.hms.common.error.NotFoundException;
import health.selam.hms.common.tenant.TenantContext;
import health.selam.hms.laboratory.catalogue.CatalogueDtos.Measure;
import health.selam.hms.laboratory.catalogue.CatalogueDtos.SearchView;
import health.selam.hms.laboratory.catalogue.CatalogueDtos.TestHit;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Finding a test the laboratory offers, by its name, code, LOINC code, other
 * names, what it measures, its department or its specimen. Every word typed
 * must begin a word of the same term. Only when nothing matches are similarly
 * spelt names offered, and the answer says that it did so: a test that merely
 * looks alike must not pass for the one asked for.
 */
@Service
public class TestSearch {

    private static final int LIMIT = 40;
    private static final int OFTEN_DAYS = 180;

    private final NamedParameterJdbcTemplate jdbc;
    private final Clock clock;

    public TestSearch(NamedParameterJdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** Why a test is in the list. */
    private record Found(String matched, String partOf) {}

    @Transactional(readOnly = true)
    public SearchView search(String typed, String department) {
        TenantContext.Principal p = TenantContext.require();
        String q = jdbc.queryForObject("SELECT lab_search_text(:q)", new MapSqlParameterSource("q", typed), String.class);
        String within = department == null || department.isBlank() ? null : department.strip();
        MapSqlParameterSource params = new MapSqlParameterSource("org", p.organizationId()).addValue("user", p.userId())
                .addValue("department", within, java.sql.Types.VARCHAR).addValue("limit", LIMIT)
                .addValue("since", Timestamp.from(Instant.now(clock).minus(OFTEN_DAYS, ChronoUnit.DAYS)));

        Map<UUID, Found> found = new LinkedHashMap<>();
        boolean approximate = false;
        if (q.isEmpty()) {
            browse(params, within != null, found);
        } else {
            matching(q, params, found);
            if (found.isEmpty() && q.length() >= 4) {
                similar(q, params, found);
                approximate = !found.isEmpty();
            }
        }
        List<String> departments = jdbc.queryForList("SELECT DISTINCT department FROM lab_test_catalog "
                + "WHERE organization_id = :org AND active ORDER BY department", params, String.class);
        return new SearchView(hits(found, params), approximate, departments);
    }

    @Transactional
    public void favourite(UUID testId, boolean on) {
        TenantContext.Principal p = TenantContext.require();
        MapSqlParameterSource params = new MapSqlParameterSource("org", p.organizationId())
                .addValue("user", p.userId()).addValue("test", testId);
        if (!on) {
            jdbc.update("DELETE FROM lab_test_favourites WHERE user_id = :user AND test_id = :test", params);
            return;
        }
        Integer known = jdbc.queryForObject("SELECT count(*) FROM lab_test_catalog WHERE id = :test "
                + "AND organization_id = :org", params, Integer.class);
        if (known == null || known == 0) {
            throw new NotFoundException("LAB_TEST_NOT_FOUND", "No laboratory test with that identifier.");
        }
        jdbc.update("INSERT INTO lab_test_favourites (user_id, test_id, organization_id) VALUES (:user, :test, :org) "
                + "ON CONFLICT DO NOTHING", params);
    }

    private void browse(MapSqlParameterSource params, boolean all, Map<UUID, Found> found) {
        jdbc.query("""
                SELECT t.id FROM lab_test_catalog t
                LEFT JOIN lab_test_favourites f ON f.test_id = t.id AND f.user_id = :user
                LEFT JOIN (SELECT test_id, count(*) AS n FROM lab_orders WHERE organization_id = :org
                    AND ordering_clinician_id = :user AND ordered_at >= :since GROUP BY test_id) o ON o.test_id = t.id
                WHERE t.organization_id = :org AND t.active
                    AND (CAST(:department AS varchar) IS NULL OR t.department = :department)""" + (all ? "" : """

                    AND (f.test_id IS NOT NULL OR o.n > 0)""") + """

                ORDER BY f.test_id IS NULL, COALESCE(o.n, 0) DESC, t.name LIMIT """ + (all ? " 200" : " :limit"),
                params, rs -> { found.put(rs.getObject("id", UUID.class), new Found(null, null)); });
    }

    private void matching(String q, MapSqlParameterSource params, Map<UUID, Found> found) {
        StringBuilder words = new StringBuilder();
        int i = 0;
        // The search text holds letters, digits and spaces only, so it cannot carry a pattern of its own.
        for (String word : q.split(" ")) {
            params.addValue("w" + i, word + "%").addValue("i" + i, "% " + word + "%");
            words.append(" AND (x.term LIKE :w").append(i).append(" OR x.term LIKE :i").append(i).append(")");
            i++;
        }
        params.addValue("q", q).addValue("prefix", q + "%");
        List<UUID> named = new ArrayList<>();
        jdbc.query("""
                SELECT * FROM (
                    SELECT DISTINCT ON (t.id) t.id, t.name, x.kind, x.label,
                        CASE x.kind WHEN 'ANALYTE' THEN 3 WHEN 'GROUP' THEN 6 ELSE 0 END
                            + CASE WHEN x.term = :q THEN 0 WHEN x.term LIKE :prefix THEN 1 ELSE 2 END AS rank
                    FROM lab_test_terms x JOIN lab_test_catalog t ON t.id = x.test_id
                    WHERE x.organization_id = :org AND t.active
                        AND (CAST(:department AS varchar) IS NULL OR t.department = :department)""" + words + """

                    ORDER BY t.id, rank, x.kind, x.position) m
                ORDER BY rank, (SELECT count(*) FROM lab_analytes a WHERE a.test_id = m.id) DESC, name LIMIT :limit""",
                params, rs -> {
                    UUID id = rs.getObject("id", UUID.class);
                    String kind = rs.getString("kind");
                    found.put(id, new Found(kind.equals("SYNONYM") || kind.equals("ANALYTE")
                            ? rs.getString("label") : null, null));
                    if (rs.getInt("rank") < 3) {
                        named.add(id);
                    }
                });
        if (named.isEmpty()) {
            return;
        }
        // The single tests inside a panel found by its name, as "blood count" also means its hemoglobin.
        jdbc.query("""
                SELECT DISTINCT ON (t.name, t.id) t.id, p.name AS panel
                FROM lab_test_catalog p JOIN lab_test_catalog t ON t.organization_id = p.organization_id
                    AND t.id <> p.id AND t.active AND t.specimen_type = p.specimen_type
                WHERE p.id IN (:named) AND p.organization_id = :org
                    AND (CAST(:department AS varchar) IS NULL OR t.department = :department)
                    AND (SELECT count(*) FROM lab_analytes a WHERE a.test_id = p.id)
                        > (SELECT count(*) FROM lab_analytes a WHERE a.test_id = t.id)
                    AND NOT EXISTS (SELECT 1 FROM lab_analytes a WHERE a.test_id = t.id AND NOT EXISTS
                        (SELECT 1 FROM lab_analytes b WHERE b.test_id = p.id AND b.code = a.code))
                ORDER BY t.name, t.id, p.name LIMIT :limit""", params.addValue("named", named),
                rs -> { found.putIfAbsent(rs.getObject("id", UUID.class), new Found(null, rs.getString("panel"))); });
    }

    private void similar(String q, MapSqlParameterSource params, Map<UUID, Found> found) {
        // How alike a word must be to count, for this transaction. The operator reads it, and can use the index.
        jdbc.query("SELECT set_config('pg_trgm.word_similarity_threshold', '0.45', true)", rs -> { });
        jdbc.query("""
                SELECT * FROM (
                    SELECT DISTINCT ON (t.id) t.id, t.name, x.kind, x.label, word_similarity(:q, x.term) AS likeness,
                        similarity(:q, x.term) AS whole
                    FROM lab_test_terms x JOIN lab_test_catalog t ON t.id = x.test_id
                    WHERE x.organization_id = :org AND t.active AND x.kind <> 'LOINC'
                        AND (CAST(:department AS varchar) IS NULL OR t.department = :department)
                        AND :q <% x.term
                    ORDER BY t.id, likeness DESC, x.kind IN ('ANALYTE', 'GROUP'), whole DESC) m
                ORDER BY likeness DESC, kind IN ('ANALYTE', 'GROUP'), whole DESC, name LIMIT 10""", params.addValue("q", q), rs -> {
                    String kind = rs.getString("kind");
                    found.put(rs.getObject("id", UUID.class), new Found(kind.equals("SYNONYM") || kind.equals("ANALYTE")
                            ? rs.getString("label") : null, null));
                });
    }

    private List<TestHit> hits(Map<UUID, Found> found, MapSqlParameterSource params) {
        if (found.isEmpty()) {
            return List.of();
        }
        params.addValue("ids", found.keySet());
        Map<UUID, List<Measure>> measures = new LinkedHashMap<>();
        jdbc.query("SELECT test_id, code, name FROM lab_analytes WHERE test_id IN (:ids) ORDER BY test_id, position",
                params, rs -> {
                    measures.computeIfAbsent(rs.getObject("test_id", UUID.class), k -> new ArrayList<>())
                            .add(new Measure(rs.getString("code"), rs.getString("name")));
                });
        Map<UUID, TestHit> hits = new LinkedHashMap<>();
        jdbc.query("""
                SELECT t.*, EXISTS (SELECT 1 FROM lab_test_favourites f WHERE f.test_id = t.id AND f.user_id = :user) AS fav,
                    (SELECT count(*) FROM lab_orders o WHERE o.organization_id = :org AND o.test_id = t.id
                        AND o.ordering_clinician_id = :user AND o.ordered_at >= :since) AS mine
                FROM lab_test_catalog t WHERE t.id IN (:ids)""", params, rs -> {
                    UUID id = rs.getObject("id", UUID.class);
                    Found why = found.get(id);
                    hits.put(id, new TestHit(id, rs.getString("code"), rs.getString("name"), rs.getString("description"),
                            rs.getString("department"), rs.getString("specimen_type"), rs.getString("container"),
                            rs.getString("collection_instructions"), rs.getInt("turnaround_minutes"), why.matched(),
                            why.partOf(), rs.getBoolean("fav"), rs.getInt("mine"),
                            measures.getOrDefault(id, List.of())));
                });
        return found.keySet().stream().map(hits::get).toList();
    }
}
