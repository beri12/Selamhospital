package health.selam.hms.clinical.plans;

import health.selam.hms.clinical.plans.PlanDtos.EntryView;
import health.selam.hms.clinical.plans.PlanDtos.GoalView;
import health.selam.hms.clinical.plans.PlanDtos.NewGoal;
import health.selam.hms.clinical.plans.PlanDtos.NewStep;
import health.selam.hms.clinical.plans.PlanDtos.PlanSummary;
import health.selam.hms.clinical.plans.PlanDtos.PlanView;
import health.selam.hms.clinical.plans.PlanDtos.StepView;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class PlanStore {

    /** What a decision about a plan needs. */
    public record PlanRow(UUID id, UUID patientId, String status, UUID leadId, String problem) {
        boolean active() {
            return "ACTIVE".equals(status);
        }
    }

    private static final String SUMMARY = """
            SELECT p.*, (SELECT count(*) FROM plan_goals g WHERE g.plan_id = p.id AND g.status <> 'DROPPED') AS goals,
                   (SELECT count(*) FROM plan_goals g WHERE g.plan_id = p.id AND g.status = 'MET') AS goals_met
              FROM treatment_plans p""";

    private final NamedParameterJdbcTemplate jdbc;

    public PlanStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** The consultation the plan starts from: this patient's, here, and not cancelled. */
    public boolean encounterFits(UUID org, UUID facility, UUID patient, UUID encounter) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM encounters WHERE id = :id AND organization_id = :org
                    AND facility_id = :facility AND patient_id = :patient AND status <> 'CANCELLED')""",
                new MapSqlParameterSource("id", encounter).addValue("org", org).addValue("facility", facility)
                        .addValue("patient", patient), Boolean.class));
    }

    public void insert(UUID id, UUID org, UUID facility, UUID patient, UUID encounter, String problem,
                       LocalDate reviewOn, UUID by, String byName, Instant at) {
        jdbc.update("""
                INSERT INTO treatment_plans (id, organization_id, facility_id, patient_id, encounter_id, problem,
                    lead_id, lead_name, review_on, started_by, started_by_name, started_at)
                VALUES (:id, :org, :facility, :patient, :encounter, :problem, :by, :byName, :review, :by, :byName, :at)""",
                new MapSqlParameterSource("id", id).addValue("org", org).addValue("facility", facility)
                        .addValue("patient", patient).addValue("encounter", encounter).addValue("problem", problem)
                        .addValue("review", reviewOn).addValue("by", by).addValue("byName", byName)
                        .addValue("at", Timestamp.from(at)));
    }

    public void addGoal(UUID plan, NewGoal g) {
        jdbc.update("""
                INSERT INTO plan_goals (id, plan_id, position, description, target_on)
                VALUES (:id, :plan, (SELECT count(*) FROM plan_goals WHERE plan_id = :plan), :text, :target)""",
                new MapSqlParameterSource("id", UUID.randomUUID()).addValue("plan", plan)
                        .addValue("text", g.description().trim()).addValue("target", g.targetOn()));
    }

    public void addStep(UUID plan, NewStep s) {
        jdbc.update("""
                INSERT INTO plan_steps (id, plan_id, position, kind, description, how_often, by_whom)
                VALUES (:id, :plan, (SELECT count(*) FROM plan_steps WHERE plan_id = :plan), :kind, :text, :often, :who)""",
                new MapSqlParameterSource("id", UUID.randomUUID()).addValue("plan", plan)
                        .addValue("kind", s.kind().name()).addValue("text", s.description().trim())
                        .addValue("often", blank(s.howOften())).addValue("who", s.byWhom().name()));
    }

    public void entry(UUID plan, String action, String subject, String note, LocalDate reviewOn, UUID by,
                      String byName, Instant at) {
        jdbc.update("""
                INSERT INTO plan_entries (plan_id, action, subject, note, review_on, by_id, by_name, at)
                VALUES (:plan, :action, :subject, :note, :review, :by, :byName, :at)""",
                new MapSqlParameterSource("plan", plan).addValue("action", action).addValue("subject", subject)
                        .addValue("note", blank(note)).addValue("review", reviewOn).addValue("by", by)
                        .addValue("byName", byName).addValue("at", Timestamp.from(at)));
    }

    /** Locked, so two people changing one plan take turns. */
    public Optional<PlanRow> lock(UUID org, UUID facility, UUID id) {
        return row(org, facility, id, " FOR UPDATE");
    }

    public Optional<PlanRow> find(UUID org, UUID facility, UUID id) {
        return row(org, facility, id, "");
    }

    private Optional<PlanRow> row(UUID org, UUID facility, UUID id, String suffix) {
        return jdbc.query("SELECT * FROM treatment_plans WHERE id = :id AND organization_id = :org "
                        + "AND facility_id = :facility" + suffix,
                new MapSqlParameterSource("id", id).addValue("org", org).addValue("facility", facility),
                (rs, i) -> new PlanRow(uuid(rs, "id"), uuid(rs, "patient_id"), rs.getString("status"),
                        uuid(rs, "lead_id"), rs.getString("problem"))).stream().findFirst();
    }

    public Optional<GoalView> goal(UUID plan, UUID id) {
        return goals(plan).stream().filter(g -> g.id().equals(id)).findFirst();
    }

    public Optional<StepView> step(UUID plan, UUID id) {
        return steps(plan).stream().filter(s -> s.id().equals(id)).findFirst();
    }

    public void settleGoal(UUID id, String status, String byName, Instant at) {
        jdbc.update("UPDATE plan_goals SET status = :status, settled_by_name = :byName, settled_at = :at WHERE id = :id",
                settled(id, status, byName, at));
    }

    public void settleStep(UUID id, String status, String byName, Instant at) {
        jdbc.update("UPDATE plan_steps SET status = :status, settled_by_name = :byName, settled_at = :at WHERE id = :id",
                settled(id, status, byName, at));
    }

    public void reviewOn(UUID id, LocalDate date) {
        jdbc.update("UPDATE treatment_plans SET review_on = :date WHERE id = :id",
                new MapSqlParameterSource("id", id).addValue("date", date));
    }

    public void lead(UUID id, UUID by, String byName) {
        jdbc.update("UPDATE treatment_plans SET lead_id = :by, lead_name = :byName WHERE id = :id",
                new MapSqlParameterSource("id", id).addValue("by", by).addValue("byName", byName));
    }

    public void close(UUID id, String status, String outcome, UUID by, String byName, Instant at) {
        jdbc.update("""
                UPDATE treatment_plans SET status = :status, outcome = :outcome, closed_by = :by,
                    closed_by_name = :byName, closed_at = :at WHERE id = :id""",
                settled(id, status, byName, at).addValue("outcome", outcome).addValue("by", by));
    }

    /** Active plans first, by review date; then the latest closed. */
    public List<PlanSummary> ofPatient(UUID org, UUID facility, UUID patient) {
        return jdbc.query(SUMMARY + """

                 WHERE p.organization_id = :org AND p.facility_id = :facility AND p.patient_id = :patient
                 ORDER BY (p.status = 'ACTIVE') DESC, CASE WHEN p.status = 'ACTIVE' THEN p.review_on END,
                          p.closed_at DESC, p.id
                 LIMIT 50""",
                new MapSqlParameterSource("org", org).addValue("facility", facility).addValue("patient", patient),
                PlanStore::summary);
    }

    public List<PlanSummary> ledBy(UUID org, UUID facility, UUID lead) {
        return jdbc.query(SUMMARY + """

                 WHERE p.organization_id = :org AND p.facility_id = :facility AND p.lead_id = :lead
                   AND p.status = 'ACTIVE'
                 ORDER BY p.review_on, p.started_at LIMIT 200""",
                new MapSqlParameterSource("org", org).addValue("facility", facility).addValue("lead", lead),
                PlanStore::summary);
    }

    public PlanView view(UUID id) {
        List<GoalView> goals = goals(id);
        List<StepView> steps = steps(id);
        List<EntryView> entries = jdbc.query("SELECT * FROM plan_entries WHERE plan_id = :id ORDER BY id DESC",
                new MapSqlParameterSource("id", id),
                (rs, i) -> new EntryView(rs.getString("action"), rs.getString("subject"), rs.getString("note"),
                        date(rs, "review_on"), rs.getString("by_name"), instant(rs, "at")));
        return jdbc.queryForObject("SELECT * FROM treatment_plans WHERE id = :id", new MapSqlParameterSource("id", id),
                (rs, i) -> new PlanView(uuid(rs, "id"), uuid(rs, "patient_id"), uuid(rs, "encounter_id"),
                        rs.getString("problem"), rs.getString("status"), uuid(rs, "lead_id"),
                        rs.getString("lead_name"), date(rs, "review_on"), rs.getString("started_by_name"),
                        instant(rs, "started_at"), rs.getString("closed_by_name"), instant(rs, "closed_at"),
                        rs.getString("outcome"), goals, steps, entries));
    }

    private List<GoalView> goals(UUID plan) {
        return jdbc.query("SELECT * FROM plan_goals WHERE plan_id = :id ORDER BY position",
                new MapSqlParameterSource("id", plan),
                (rs, i) -> new GoalView(uuid(rs, "id"), rs.getString("description"), date(rs, "target_on"),
                        rs.getString("status"), rs.getString("settled_by_name"), instant(rs, "settled_at")));
    }

    private List<StepView> steps(UUID plan) {
        return jdbc.query("SELECT * FROM plan_steps WHERE plan_id = :id ORDER BY position",
                new MapSqlParameterSource("id", plan),
                (rs, i) -> new StepView(uuid(rs, "id"), rs.getString("kind"), rs.getString("description"),
                        rs.getString("how_often"), rs.getString("by_whom"), rs.getString("status"),
                        rs.getString("settled_by_name"), instant(rs, "settled_at")));
    }

    private static PlanSummary summary(ResultSet rs, int i) throws SQLException {
        return new PlanSummary(uuid(rs, "id"), uuid(rs, "patient_id"), rs.getString("problem"),
                rs.getString("status"), uuid(rs, "lead_id"), rs.getString("lead_name"), date(rs, "review_on"),
                instant(rs, "started_at"), instant(rs, "closed_at"), rs.getInt("goals"), rs.getInt("goals_met"));
    }

    private static MapSqlParameterSource settled(UUID id, String status, String byName, Instant at) {
        return new MapSqlParameterSource("id", id).addValue("status", status).addValue("byName", byName)
                .addValue("at", Timestamp.from(at));
    }

    private static UUID uuid(ResultSet rs, String column) throws SQLException {
        return rs.getObject(column, UUID.class);
    }

    private static LocalDate date(ResultSet rs, String column) throws SQLException {
        return rs.getObject(column, LocalDate.class);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp t = rs.getTimestamp(column);
        return t == null ? null : t.toInstant();
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
