package health.selam.hms.appointment.booking;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class AppointmentStore {

    private static final String SELECT = """
            SELECT a.*, t.id AS ticket_id, t.ticket_number
            FROM appointments a LEFT JOIN queue_tickets t ON t.appointment_id = a.id
            """;

    private static final RowMapper<Appointment> ROW = (rs, n) -> new Appointment(
            rs.getObject("id", UUID.class), rs.getObject("organization_id", UUID.class),
            rs.getObject("facility_id", UUID.class), rs.getObject("patient_id", UUID.class),
            rs.getObject("doctor_id", UUID.class), rs.getObject("department_id", UUID.class),
            rs.getObject("slot_id", UUID.class), rs.getObject("schedule_id", UUID.class),
            rs.getString("appointment_type"), rs.getTimestamp("scheduled_start").toInstant(),
            rs.getTimestamp("scheduled_end").toInstant(), rs.getString("status"), rs.getString("reason"),
            rs.getString("cancel_reason"), rs.getString("room"), instant(rs.getTimestamp("checked_in_at")),
            rs.getObject("ticket_id", UUID.class), rs.getString("ticket_number"));

    private final NamedParameterJdbcTemplate jdbc;

    public AppointmentStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Takes a slot. Returns false when the doctor already has a slot taken at
     * that start: the unique key decides, so two desks booking at once cannot
     * both succeed.
     */
    public boolean takeSlot(UUID slotId, Appointment a) {
        return jdbc.update("""
                INSERT INTO appointment_slots (id, organization_id, facility_id, doctor_id, slot_start, slot_end,
                                               status, schedule_id)
                VALUES (:id, :org, :facility, :doctor, :start, :end, 'BOOKED', :schedule)
                ON CONFLICT (doctor_id, slot_start) DO NOTHING""",
                new MapSqlParameterSource("id", slotId).addValue("org", a.organizationId())
                        .addValue("facility", a.facilityId()).addValue("doctor", a.doctorId())
                        .addValue("start", Timestamp.from(a.start())).addValue("end", Timestamp.from(a.end()))
                        .addValue("schedule", a.scheduleId())) > 0;
    }

    public void releaseSlot(UUID slotId) {
        jdbc.update("DELETE FROM appointment_slots WHERE id = :id", new MapSqlParameterSource("id", slotId));
    }

    public void insert(Appointment a, UUID actor, Instant now) {
        jdbc.update("""
                INSERT INTO appointments (id, organization_id, facility_id, patient_id, doctor_id, department_id,
                    slot_id, schedule_id, appointment_type, scheduled_start, scheduled_end, status, reason, room,
                    booked_by, booked_channel, created_at, updated_at)
                VALUES (:id, :org, :facility, :patient, :doctor, :department, :slot, :schedule, :type, :start, :end,
                    'BOOKED', :reason, :room, :actor, 'DESK', :now, :now)""",
                new MapSqlParameterSource("id", a.id()).addValue("org", a.organizationId())
                        .addValue("facility", a.facilityId()).addValue("patient", a.patientId())
                        .addValue("doctor", a.doctorId()).addValue("department", a.departmentId())
                        .addValue("slot", a.slotId()).addValue("schedule", a.scheduleId()).addValue("type", a.type())
                        .addValue("start", Timestamp.from(a.start())).addValue("end", Timestamp.from(a.end()))
                        .addValue("reason", a.reason()).addValue("room", a.room()).addValue("actor", actor)
                        .addValue("now", Timestamp.from(now)));
    }

    /** Moves a booked appointment to another slot. */
    public void move(UUID id, UUID slotId, UUID scheduleId, UUID doctorId, UUID departmentId, String room,
                     Instant start, Instant end, UUID actor, Instant now) {
        jdbc.update("""
                UPDATE appointments SET slot_id = :slot, schedule_id = :schedule, doctor_id = :doctor,
                    department_id = :department, room = :room, scheduled_start = :start, scheduled_end = :end,
                    updated_at = :now, status_changed_by = :actor, version = version + 1
                WHERE id = :id""",
                new MapSqlParameterSource("id", id).addValue("slot", slotId).addValue("schedule", scheduleId)
                        .addValue("doctor", doctorId).addValue("department", departmentId).addValue("room", room)
                        .addValue("start", Timestamp.from(start)).addValue("end", Timestamp.from(end))
                        .addValue("actor", actor).addValue("now", Timestamp.from(now)));
    }

    public void setStatus(UUID id, String status, String cancelReason, boolean dropSlot, UUID actor, Instant now) {
        jdbc.update("""
                UPDATE appointments SET status = :status,
                    cancel_reason = COALESCE(:reason, cancel_reason),
                    slot_id = CASE WHEN :drop THEN NULL ELSE slot_id END,
                    checked_in_at = CASE WHEN :status = 'CHECKED_IN' THEN :now ELSE checked_in_at END,
                    status_changed_at = :now, status_changed_by = :actor, updated_at = :now, version = version + 1
                WHERE id = :id""",
                new MapSqlParameterSource("id", id).addValue("status", status).addValue("reason", cancelReason)
                        .addValue("drop", dropSlot).addValue("actor", actor).addValue("now", Timestamp.from(now)));
    }

    /** The appointment at this facility, locked for the rest of the transaction. */
    public Optional<Appointment> lock(UUID organizationId, UUID facilityId, UUID id) {
        List<UUID> locked = jdbc.queryForList("""
                SELECT id FROM appointments WHERE id = :id AND organization_id = :org AND facility_id = :facility
                FOR UPDATE""",
                new MapSqlParameterSource("id", id).addValue("org", organizationId).addValue("facility", facilityId),
                UUID.class);
        return locked.isEmpty() ? Optional.empty() : find(organizationId, facilityId, id);
    }

    public Optional<Appointment> find(UUID organizationId, UUID facilityId, UUID id) {
        return jdbc.query(SELECT + " WHERE a.id = :id AND a.organization_id = :org AND a.facility_id = :facility",
                new MapSqlParameterSource("id", id).addValue("org", organizationId).addValue("facility", facilityId),
                ROW).stream().findFirst();
    }

    public List<Appointment> between(UUID organizationId, UUID facilityId, UUID doctorId, Instant from, Instant to) {
        return jdbc.query(SELECT + """
                 WHERE a.organization_id = :org AND a.facility_id = :facility
                   AND a.scheduled_start >= :from AND a.scheduled_start < :to
                   AND (CAST(:doctor AS uuid) IS NULL OR a.doctor_id = :doctor)
                 ORDER BY a.scheduled_start""",
                new MapSqlParameterSource("org", organizationId).addValue("facility", facilityId)
                        .addValue("doctor", doctorId).addValue("from", Timestamp.from(from))
                        .addValue("to", Timestamp.from(to)), ROW);
    }

    /** A patient's appointments at any facility of the organisation, from {@code from}, soonest first. */
    public List<Appointment> ofPatient(UUID organizationId, UUID patientId, Instant from) {
        return jdbc.query(SELECT + """
                 WHERE a.organization_id = :org AND a.patient_id = :patient AND a.scheduled_end >= :from
                 ORDER BY a.scheduled_start LIMIT 50""",
                new MapSqlParameterSource("org", organizationId).addValue("patient", patientId)
                        .addValue("from", Timestamp.from(from)), ROW);
    }

    /** Whether the patient holds another live appointment overlapping [start, end). */
    public boolean patientBusy(UUID organizationId, UUID patientId, Instant start, Instant end, UUID except) {
        Boolean busy = jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM appointments
                    WHERE organization_id = :org AND patient_id = :patient
                      AND status IN ('BOOKED', 'CHECKED_IN', 'IN_CONSULTATION')
                      AND scheduled_start < :end AND scheduled_end > :start
                      AND (CAST(:except AS uuid) IS NULL OR id <> :except))""",
                new MapSqlParameterSource("org", organizationId).addValue("patient", patientId)
                        .addValue("start", Timestamp.from(start)).addValue("end", Timestamp.from(end))
                        .addValue("except", except), Boolean.class);
        return Boolean.TRUE.equals(busy);
    }

    /** Taken slots of a doctor in [from, to): slot start to appointment id. */
    public List<Object[]> takenSlots(UUID doctorId, Instant from, Instant to) {
        return jdbc.query("""
                SELECT s.slot_start, a.id AS appointment_id
                FROM appointment_slots s LEFT JOIN appointments a ON a.slot_id = s.id
                WHERE s.doctor_id = :doctor AND s.slot_start >= :from AND s.slot_start < :to""",
                new MapSqlParameterSource("doctor", doctorId).addValue("from", Timestamp.from(from))
                        .addValue("to", Timestamp.from(to)),
                (rs, n) -> new Object[] {rs.getTimestamp("slot_start").toInstant(),
                        rs.getObject("appointment_id", UUID.class)});
    }

    private static Instant instant(Timestamp t) {
        return t == null ? null : t.toInstant();
    }
}
