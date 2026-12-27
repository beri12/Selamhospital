package health.selam.hms.notification.task;

import health.selam.hms.notification.task.TaskDtos.TaskEvent;
import health.selam.hms.notification.task.TaskDtos.TaskView;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class TaskStore {

    private static final RowMapper<TaskView> ROW = (rs, n) -> new TaskView(rs.getObject("id", UUID.class),
            rs.getString("title"), rs.getString("details"), rs.getString("priority"), instant(rs.getTimestamp("due_at")),
            rs.getObject("patient_id", UUID.class), rs.getObject("assignee_id", UUID.class),
            rs.getString("assignee_name"), rs.getString("assignee_role"), rs.getString("status"),
            rs.getObject("created_by", UUID.class), rs.getString("created_by_name"), instant(rs.getTimestamp("created_at")),
            rs.getString("closed_by_name"), instant(rs.getTimestamp("closed_at")), rs.getString("close_note"));

    private static final String SELECT = """
            SELECT t.*, s.full_name AS assignee_name FROM tasks t
            LEFT JOIN staff_reference s ON s.user_id = t.assignee_id
            WHERE t.organization_id = :org AND t.facility_id = :facility""";
    /** Urgent first, then what is due soonest, then the oldest. */
    private static final String ORDER = " ORDER BY t.priority = 'URGENT' DESC, t.due_at NULLS LAST, t.created_at, t.id LIMIT 200";

    private final NamedParameterJdbcTemplate jdbc;

    public TaskStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(UUID organizationId, UUID facilityId, TaskView t) {
        jdbc.update("""
                INSERT INTO tasks (id, organization_id, facility_id, title, details, priority, due_at, patient_id,
                                   assignee_id, assignee_role, created_by, created_by_name, created_at)
                VALUES (:id, :org, :facility, :title, :details, :priority, :due, :patient, :assignee, :role, :by, :name, :at)""",
                at(organizationId, facilityId).addValue("id", t.id()).addValue("title", t.title())
                        .addValue("details", t.details()).addValue("priority", t.priority())
                        .addValue("due", t.dueAt() == null ? null : Timestamp.from(t.dueAt()))
                        .addValue("patient", t.patientId()).addValue("assignee", t.assigneeId())
                        .addValue("role", t.assigneeRole()).addValue("by", t.createdBy())
                        .addValue("name", t.createdByName()).addValue("at", Timestamp.from(t.createdAt())));
    }

    public List<TaskView> assignedTo(UUID org, UUID facility, UUID me) {
        return jdbc.query(SELECT + " AND t.status = 'OPEN' AND t.assignee_id = :me" + ORDER,
                at(org, facility).addValue("me", me), ROW);
    }

    /** Waiting for someone of these roles to take. */
    public List<TaskView> waitingFor(UUID org, UUID facility, Set<String> roles) {
        return jdbc.query(SELECT + " AND t.status = 'OPEN' AND t.assignee_id IS NULL AND t.assignee_role IN (:roles)" + ORDER,
                at(org, facility).addValue("roles", roles), ROW);
    }

    public List<TaskView> createdBy(UUID org, UUID facility, UUID me) {
        return jdbc.query(SELECT + " AND t.status = 'OPEN' AND t.created_by = :me" + ORDER,
                at(org, facility).addValue("me", me), ROW);
    }

    public List<TaskView> closedSince(UUID org, UUID facility, UUID me, Instant since) {
        return jdbc.query(SELECT + " AND t.status <> 'OPEN' AND t.closed_at >= :since "
                + "AND (t.created_by = :me OR t.assignee_id = :me) ORDER BY t.closed_at DESC, t.id LIMIT 200",
                at(org, facility).addValue("me", me).addValue("since", Timestamp.from(since)), ROW);
    }

    public Optional<TaskView> find(UUID org, UUID facility, UUID id) {
        return jdbc.query(SELECT + " AND t.id = :id", at(org, facility).addValue("id", id), ROW).stream().findFirst();
    }

    /** Holds the task until the transaction ends, so two people cannot both take it. */
    public Optional<TaskView> lock(UUID org, UUID facility, UUID id) {
        return jdbc.query(SELECT + " AND t.id = :id FOR UPDATE OF t", at(org, facility).addValue("id", id), ROW)
                .stream().findFirst();
    }

    public void assign(UUID id, UUID assigneeId, String role) {
        jdbc.update("UPDATE tasks SET assignee_id = :assignee, assignee_role = :role WHERE id = :id",
                new MapSqlParameterSource("id", id).addValue("assignee", assigneeId).addValue("role", role));
    }

    public void close(UUID id, String status, String byName, String note, Instant at) {
        jdbc.update("UPDATE tasks SET status = :status, closed_by_name = :by, close_note = :note, closed_at = :at WHERE id = :id",
                new MapSqlParameterSource("id", id).addValue("status", status).addValue("by", byName)
                        .addValue("note", note).addValue("at", Timestamp.from(at)));
    }

    public void event(UUID taskId, String action, UUID by, String byName, String givenTo, String note, Instant at) {
        jdbc.update("""
                INSERT INTO task_events (task_id, action, by_id, by_name, given_to, note, at)
                VALUES (:task, :action, :by, :name, :to, :note, :at)""",
                new MapSqlParameterSource("task", taskId).addValue("action", action).addValue("by", by)
                        .addValue("name", byName).addValue("to", givenTo).addValue("note", note)
                        .addValue("at", Timestamp.from(at)));
    }

    public List<TaskEvent> history(UUID taskId) {
        return jdbc.query("SELECT * FROM task_events WHERE task_id = :id ORDER BY id", new MapSqlParameterSource("id", taskId),
                (rs, n) -> new TaskEvent(rs.getString("action"), rs.getString("by_name"), rs.getString("given_to"),
                        rs.getString("note"), instant(rs.getTimestamp("at"))));
    }

    private static MapSqlParameterSource at(UUID org, UUID facility) {
        return new MapSqlParameterSource("org", org).addValue("facility", facility);
    }

    private static Instant instant(Timestamp t) {
        return t == null ? null : t.toInstant();
    }
}
