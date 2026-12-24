package health.selam.hms.appointment.schedule;

import java.sql.Date;
import java.sql.Time;
import java.sql.Timestamp;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class ScheduleStore {

    private static final RowMapper<Schedule> ROW = (rs, n) -> new Schedule(
            rs.getObject("id", UUID.class), rs.getObject("organization_id", UUID.class),
            rs.getObject("facility_id", UUID.class), rs.getObject("doctor_id", UUID.class),
            rs.getObject("department_id", UUID.class), DayOfWeek.of(rs.getInt("day_of_week")),
            rs.getTime("start_time").toLocalTime(), rs.getTime("end_time").toLocalTime(), rs.getInt("slot_minutes"),
            rs.getString("room"), rs.getDate("valid_from").toLocalDate(),
            rs.getDate("valid_to") == null ? null : rs.getDate("valid_to").toLocalDate());

    private final NamedParameterJdbcTemplate jdbc;

    public ScheduleStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(Schedule s, UUID actor, Instant now) {
        jdbc.update("""
                INSERT INTO doctor_schedules (id, organization_id, facility_id, doctor_id, department_id, day_of_week,
                    start_time, end_time, slot_minutes, room, valid_from, valid_to, created_at, created_by,
                    updated_at, updated_by)
                VALUES (:id, :org, :facility, :doctor, :department, :day, :start, :end, :slot, :room, :from, :to,
                    :now, :actor, :now, :actor)""",
                new MapSqlParameterSource("id", s.id()).addValue("org", s.organizationId())
                        .addValue("facility", s.facilityId()).addValue("doctor", s.doctorId())
                        .addValue("department", s.departmentId()).addValue("day", s.day().getValue())
                        .addValue("start", Time.valueOf(s.start())).addValue("end", Time.valueOf(s.end()))
                        .addValue("slot", s.slotMinutes()).addValue("room", s.room())
                        .addValue("from", Date.valueOf(s.validFrom()))
                        .addValue("to", s.validTo() == null ? null : Date.valueOf(s.validTo()))
                        .addValue("now", Timestamp.from(now)).addValue("actor", actor));
    }

    public void end(UUID id, LocalDate lastDay, UUID actor, Instant now) {
        jdbc.update("""
                UPDATE doctor_schedules SET valid_to = :last, updated_at = :now, updated_by = :actor WHERE id = :id""",
                new MapSqlParameterSource("id", id).addValue("last", Date.valueOf(lastDay))
                        .addValue("now", Timestamp.from(now)).addValue("actor", actor));
    }

    public Optional<Schedule> find(UUID organizationId, UUID facilityId, UUID id) {
        return jdbc.query("""
                SELECT * FROM doctor_schedules WHERE id = :id AND organization_id = :org AND facility_id = :facility
                FOR UPDATE""",
                new MapSqlParameterSource("id", id).addValue("org", organizationId).addValue("facility", facilityId),
                ROW).stream().findFirst();
    }

    /** Sessions at a facility still running on or after {@code from}. */
    public List<Schedule> current(UUID organizationId, UUID facilityId, LocalDate from) {
        return jdbc.query("""
                SELECT * FROM doctor_schedules
                WHERE organization_id = :org AND facility_id = :facility AND (valid_to IS NULL OR valid_to >= :from)
                ORDER BY day_of_week, start_time""",
                new MapSqlParameterSource("org", organizationId).addValue("facility", facilityId)
                        .addValue("from", Date.valueOf(from)), ROW);
    }

    /**
     * Every session of a doctor at any facility of the organisation, locked
     * for the rest of the transaction, so two administrators cannot add
     * clashing sessions at the same moment.
     */
    public List<Schedule> ofDoctorForUpdate(UUID organizationId, UUID doctorId) {
        jdbc.queryForList("SELECT pg_advisory_xact_lock(hashtext(:key))",
                new MapSqlParameterSource("key", "doctor-schedule:" + doctorId));
        return jdbc.query("SELECT * FROM doctor_schedules WHERE organization_id = :org AND doctor_id = :doctor",
                new MapSqlParameterSource("org", organizationId).addValue("doctor", doctorId), ROW);
    }

    /** The doctor's sessions at this facility that run on {@code date}. */
    public List<Schedule> ofDoctorOn(UUID organizationId, UUID facilityId, UUID doctorId, LocalDate date) {
        return jdbc.query("""
                SELECT * FROM doctor_schedules
                WHERE organization_id = :org AND facility_id = :facility AND doctor_id = :doctor
                  AND day_of_week = :day AND valid_from <= :date AND (valid_to IS NULL OR valid_to >= :date)""",
                new MapSqlParameterSource("org", organizationId).addValue("facility", facilityId)
                        .addValue("doctor", doctorId).addValue("day", date.getDayOfWeek().getValue())
                        .addValue("date", Date.valueOf(date)), ROW);
    }

    /** Booked appointments of a schedule starting at or after {@code from}. */
    public int bookedFrom(UUID scheduleId, Instant from) {
        Integer n = jdbc.queryForObject("""
                SELECT COUNT(*) FROM appointments
                WHERE schedule_id = :id AND status = 'BOOKED' AND scheduled_start >= :from""",
                new MapSqlParameterSource("id", scheduleId).addValue("from", Timestamp.from(from)), Integer.class);
        return n == null ? 0 : n;
    }
}
