package health.selam.hms.appointment.schedule;

import health.selam.hms.appointment.api.AppointmentDtos.CreateScheduleRequest;
import health.selam.hms.appointment.api.AppointmentDtos.DepartmentView;
import health.selam.hms.appointment.api.AppointmentDtos.DoctorView;
import health.selam.hms.appointment.api.AppointmentDtos.ScheduleView;
import health.selam.hms.appointment.reference.DepartmentReference;
import health.selam.hms.appointment.reference.References;
import health.selam.hms.appointment.reference.StaffReference;
import health.selam.hms.appointment.support.Workplace;
import health.selam.hms.appointment.support.Workplaces;
import health.selam.hms.common.audit.Audited;
import health.selam.hms.common.error.ConflictException;
import health.selam.hms.common.error.NotFoundException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Doctors' weekly clinic sessions at the facility the administrator is
 * working at. A session names a doctor who works there and an open clinic of
 * that facility, and may not clash with any other session of the same doctor,
 * at any facility: a doctor is in one place at a time.
 */
@Service
public class ScheduleService {

    private final ScheduleStore schedules;
    private final References references;
    private final Workplaces workplaces;
    private final Clock clock;

    public ScheduleService(ScheduleStore schedules, References references, Workplaces workplaces, Clock clock) {
        this.schedules = schedules;
        this.references = references;
        this.workplaces = workplaces;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<DoctorView> doctors() {
        Workplace w = workplaces.current();
        return references.doctorsAt(w.organizationId(), w.facilityId()).stream()
                .map(d -> new DoctorView(d.userId(), d.fullName())).toList();
    }

    @Transactional(readOnly = true)
    public List<DepartmentView> clinics() {
        Workplace w = workplaces.current();
        return references.clinics(w.organizationId(), w.facilityId()).stream()
                .map(d -> new DepartmentView(d.departmentId(), d.code(), d.name())).toList();
    }

    @Transactional(readOnly = true)
    public List<ScheduleView> current() {
        Workplace w = workplaces.current();
        LocalDate today = LocalDate.now(clock.withZone(w.zone()));
        Map<UUID, String> names = new HashMap<>();
        return schedules.current(w.organizationId(), w.facilityId(), today).stream()
                .map(s -> view(w, s, names)).toList();
    }

    @Transactional
    @Audited(action = "SCHEDULE_CREATE", resourceType = "schedule")
    public ScheduleView create(CreateScheduleRequest r) {
        Workplace w = workplaces.open("Clinic sessions cannot be added there.");
        LocalDate today = LocalDate.now(clock.withZone(w.zone()));
        if (!r.endTime().isAfter(r.startTime())) {
            throw new ConflictException("SCHEDULE_TIMES", "The session must end after it starts, on the same day.");
        }
        if (r.validTo() != null && r.validTo().isBefore(r.validFrom())) {
            throw new ConflictException("SCHEDULE_DATES", "The last day cannot be before the first day.");
        }
        if (r.validFrom().isBefore(today)) {
            throw new ConflictException("SCHEDULE_DATES", "A new session cannot start in the past.");
        }
        requireBookableDoctor(w, r.doctorId());
        requireOpenClinic(w, r.departmentId());

        Schedule s = new Schedule(UUID.randomUUID(), w.organizationId(), w.facilityId(), r.doctorId(),
                r.departmentId(), r.day(), r.startTime(), r.endTime(), r.slotMinutes(), blankToNull(r.room()),
                r.validFrom(), r.validTo());
        for (Schedule other : schedules.ofDoctorForUpdate(w.organizationId(), r.doctorId())) {
            if (SlotPlanner.clash(s, other)) {
                String where = other.facilityId().equals(w.facilityId()) ? "here" : "at another facility";
                throw new ConflictException("SCHEDULE_CLASH", "This doctor already has a " + other.day()
                        .getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.ENGLISH) + " session from "
                        + other.start() + " to " + other.end() + " " + where + " in those dates.");
            }
        }
        schedules.insert(s, w.userId(), Instant.now(clock));
        return view(w, s, new HashMap<>());
    }

    /**
     * Ends a session after {@code lastDay}. Refused while patients are still
     * booked after that day: they must be moved or cancelled first, so no one
     * is left holding an appointment with a clinic that no longer runs.
     */
    @Transactional
    @Audited(action = "SCHEDULE_END", resourceType = "schedule")
    public ScheduleView end(UUID scheduleId, LocalDate lastDay) {
        Workplace w = workplaces.current();
        Schedule s = schedules.find(w.organizationId(), w.facilityId(), scheduleId)
                .orElseThrow(() -> new NotFoundException("SCHEDULE_NOT_FOUND", "No such session at this facility."));
        LocalDate today = LocalDate.now(clock.withZone(w.zone()));
        if (lastDay.isBefore(s.validFrom()) || lastDay.isBefore(today.minusDays(1))) {
            throw new ConflictException("SCHEDULE_DATES",
                    "The last day must be on or after the first day, and no earlier than yesterday.");
        }
        Instant after = lastDay.plusDays(1).atStartOfDay(w.zone()).toInstant();
        int booked = schedules.bookedFrom(scheduleId, after);
        if (booked > 0) {
            throw new ConflictException("SCHEDULE_HAS_BOOKINGS", booked + " patient" + (booked == 1 ? " is" : "s are")
                    + " booked in this session after " + lastDay + ". Move or cancel those appointments first.");
        }
        schedules.end(scheduleId, lastDay, w.userId(), Instant.now(clock));
        Schedule ended = new Schedule(s.id(), s.organizationId(), s.facilityId(), s.doctorId(), s.departmentId(),
                s.day(), s.start(), s.end(), s.slotMinutes(), s.room(), s.validFrom(), lastDay);
        return view(w, ended, new HashMap<>());
    }

    /** A doctor who works at this facility, with an account that is not suspended. */
    public StaffReference requireBookableDoctor(Workplace w, UUID doctorId) {
        StaffReference d = references.staff(w.organizationId(), doctorId).orElseThrow(() ->
                new ConflictException("DOCTOR_NOT_KNOWN", "Appointments do not know this doctor. If the account "
                        + "was set up in the last few minutes, try again shortly."));
        if (!d.isDoctor() || !d.worksAt(w.facilityId())) {
            throw new ConflictException("DOCTOR_NOT_HERE", d.fullName() + " is not a doctor at " + w.facilityName() + ".");
        }
        if (!d.working()) {
            throw new ConflictException("DOCTOR_UNAVAILABLE", d.fullName() + "'s account is suspended.");
        }
        return d;
    }

    /** An open clinic of this facility. */
    public DepartmentReference requireOpenClinic(Workplace w, UUID departmentId) {
        DepartmentReference d = references.department(w.organizationId(), departmentId)
                .filter(x -> x.facilityId().equals(w.facilityId()))
                .orElseThrow(() -> new ConflictException("DEPARTMENT_NOT_KNOWN",
                        "That department is not one of " + w.facilityName() + "'s, or has not reached appointments yet."));
        if (!d.clinical()) {
            throw new ConflictException("DEPARTMENT_NOT_CLINIC", d.name() + " is not a clinic.");
        }
        if (!d.active()) {
            throw new ConflictException("DEPARTMENT_INACTIVE", d.name() + " is closed.");
        }
        return d;
    }

    private ScheduleView view(Workplace w, Schedule s, Map<UUID, String> names) {
        String doctor = names.computeIfAbsent(s.doctorId(), id -> references.staff(w.organizationId(), id)
                .map(StaffReference::fullName).orElse(null));
        String department = names.computeIfAbsent(s.departmentId(), id -> references.department(w.organizationId(), id)
                .map(DepartmentReference::name).orElse(null));
        return new ScheduleView(s.id(), s.doctorId(), doctor, s.departmentId(), department, s.day(), s.start(),
                s.end(), s.slotMinutes(), s.room(), s.validFrom(), s.validTo());
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
