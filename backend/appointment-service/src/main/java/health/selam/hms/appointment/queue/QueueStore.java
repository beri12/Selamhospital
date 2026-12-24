package health.selam.hms.appointment.queue;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class QueueStore {

    /**
     * Red, orange, yellow first; then green and not yet triaged together, by arrival, so nobody waits longer
     * for not having been assessed yet; blue last.
     */
    static final String BOARD_ORDER = """
            CASE t.triage_level WHEN 'RED' THEN 1 WHEN 'ORANGE' THEN 2 WHEN 'YELLOW' THEN 3 WHEN 'BLUE' THEN 5
                ELSE 4 END, t.issued_at, t.ticket_number""";

    private static final String SELECT = """
            SELECT t.*, q.facility_id, q.department_id, q.queue_date
            FROM queue_tickets t JOIN queues q ON q.id = t.queue_id
            """;

    private static final RowMapper<Ticket> ROW = (rs, n) -> new Ticket(
            rs.getObject("id", UUID.class), rs.getObject("queue_id", UUID.class),
            rs.getObject("facility_id", UUID.class), rs.getObject("department_id", UUID.class),
            rs.getDate("queue_date").toLocalDate(), rs.getObject("patient_id", UUID.class),
            rs.getObject("appointment_id", UUID.class), rs.getString("ticket_number"), rs.getString("triage_level"),
            rs.getString("status"), rs.getTimestamp("issued_at").toInstant(),
            rs.getTimestamp("called_at") == null ? null : rs.getTimestamp("called_at").toInstant(),
            rs.getString("room"));

    private final NamedParameterJdbcTemplate jdbc;

    public QueueStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Today's queue of a clinic, made on first use. */
    public UUID queue(UUID organizationId, UUID facilityId, UUID departmentId, LocalDate date, String prefix) {
        MapSqlParameterSource p = new MapSqlParameterSource("id", UUID.randomUUID()).addValue("org", organizationId)
                .addValue("facility", facilityId).addValue("department", departmentId)
                .addValue("date", Date.valueOf(date)).addValue("prefix", prefix);
        jdbc.update("""
                INSERT INTO queues (id, organization_id, facility_id, department_id, queue_date, prefix)
                VALUES (:id, :org, :facility, :department, :date, :prefix)
                ON CONFLICT (facility_id, department_id, queue_date) DO NOTHING""", p);
        return jdbc.queryForObject("""
                SELECT id FROM queues WHERE facility_id = :facility AND department_id = :department
                  AND queue_date = :date""", p, UUID.class);
    }

    public Optional<UUID> existingQueue(UUID facilityId, UUID departmentId, LocalDate date) {
        return jdbc.queryForList("""
                SELECT id FROM queues WHERE facility_id = :facility AND department_id = :department
                  AND queue_date = :date""",
                new MapSqlParameterSource("facility", facilityId).addValue("department", departmentId)
                        .addValue("date", Date.valueOf(date)), UUID.class).stream().findFirst();
    }

    /** The next ticket number of a queue, such as OPD-007. The row lock keeps numbers unique and in order. */
    public String nextNumber(UUID queueId) {
        Map<String, Object> row = jdbc.queryForMap("""
                UPDATE queues SET last_number = last_number + 1 WHERE id = :id RETURNING prefix, last_number""",
                new MapSqlParameterSource("id", queueId));
        return row.get("prefix") + "-" + String.format("%03d", ((Number) row.get("last_number")).intValue());
    }

    public void insert(UUID id, UUID queueId, UUID organizationId, UUID patientId, UUID appointmentId, String number,
                       UUID actor, Instant now) {
        jdbc.update("""
                INSERT INTO queue_tickets (id, queue_id, organization_id, patient_id, appointment_id, ticket_number,
                                           issued_at, issued_by)
                VALUES (:id, :queue, :org, :patient, :appointment, :number, :now, :actor)""",
                new MapSqlParameterSource("id", id).addValue("queue", queueId).addValue("org", organizationId)
                        .addValue("patient", patientId).addValue("appointment", appointmentId)
                        .addValue("number", number).addValue("now", Timestamp.from(now)).addValue("actor", actor));
    }

    /** Waiting, called and in the room, in the order the board shows them. */
    public List<Ticket> active(UUID queueId) {
        return jdbc.query(SELECT + " WHERE t.queue_id = :queue AND t.status IN ('WAITING', 'CALLED', 'IN_ROOM') "
                        + "ORDER BY " + BOARD_ORDER,
                new MapSqlParameterSource("queue", queueId), ROW);
    }

    public int served(UUID queueId) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM queue_tickets WHERE queue_id = :queue AND status = 'SERVED'",
                new MapSqlParameterSource("queue", queueId), Integer.class);
        return n == null ? 0 : n;
    }

    /** The ticket at this facility, locked for the rest of the transaction. */
    public Optional<Ticket> lock(UUID organizationId, UUID facilityId, UUID ticketId) {
        return jdbc.query(SELECT + """
                 WHERE t.id = :id AND t.organization_id = :org AND q.facility_id = :facility FOR UPDATE OF t""",
                new MapSqlParameterSource("id", ticketId).addValue("org", organizationId)
                        .addValue("facility", facilityId), ROW).stream().findFirst();
    }

    /**
     * The first waiting ticket, locked; a ticket another clinician is calling at
     * this moment is skipped rather than waited for, so two rooms calling at
     * once get two different patients.
     */
    public Optional<Ticket> lockNextWaiting(UUID queueId) {
        return jdbc.query(SELECT + " WHERE t.queue_id = :queue AND t.status = 'WAITING' ORDER BY " + BOARD_ORDER
                        + " LIMIT 1 FOR UPDATE OF t SKIP LOCKED",
                new MapSqlParameterSource("queue", queueId), ROW).stream().findFirst();
    }

    public void call(UUID ticketId, String room, UUID actor, Instant now) {
        jdbc.update("""
                UPDATE queue_tickets SET status = 'CALLED', called_at = :now, called_by = :actor, room = :room
                WHERE id = :id""",
                new MapSqlParameterSource("id", ticketId).addValue("room", room).addValue("actor", actor)
                        .addValue("now", Timestamp.from(now)));
    }

    public void setStatus(UUID ticketId, String status, Instant now) {
        jdbc.update("""
                UPDATE queue_tickets SET status = :status,
                    served_at = CASE WHEN :status = 'SERVED' THEN :now ELSE served_at END,
                    ended_at = CASE WHEN :status IN ('SERVED', 'ABANDONED') THEN :now ELSE ended_at END
                WHERE id = :id""",
                new MapSqlParameterSource("id", ticketId).addValue("status", status)
                        .addValue("now", Timestamp.from(now)));
    }

    /** Sets the level unless a newer assessment already set it. True when it changed. */
    public boolean setTriage(UUID ticketId, String level, UUID assessmentId, Instant assessedAt) {
        return jdbc.update("""
                UPDATE queue_tickets SET triage_level = :level, triage_assessment_id = :assessment,
                    triage_recorded_at = :at
                WHERE id = :id AND (triage_recorded_at IS NULL OR triage_recorded_at < :at)""",
                new MapSqlParameterSource("id", ticketId).addValue("level", level).addValue("assessment", assessmentId)
                        .addValue("at", java.sql.Timestamp.from(assessedAt))) == 1;
    }
}
