package health.selam.hms.appointment.booking;

import health.selam.hms.appointment.api.AppointmentDtos.AppointmentView;
import health.selam.hms.appointment.api.AppointmentDtos.BookRequest;
import health.selam.hms.appointment.api.AppointmentDtos.DayView;
import health.selam.hms.appointment.api.AppointmentDtos.SlotState;
import health.selam.hms.appointment.api.AppointmentDtos.SlotView;
import health.selam.hms.appointment.api.AppointmentDtos.TicketView;
import health.selam.hms.common.patient.PatientDirectory;
import health.selam.hms.appointment.queue.QueueService;
import health.selam.hms.appointment.reference.DepartmentReference;
import health.selam.hms.appointment.reference.References;
import health.selam.hms.common.facility.FacilityReference;
import health.selam.hms.common.facility.FacilityReferences;
import health.selam.hms.appointment.reference.StaffReference;
import health.selam.hms.appointment.schedule.Schedule;
import health.selam.hms.appointment.schedule.ScheduleService;
import health.selam.hms.appointment.schedule.ScheduleStore;
import health.selam.hms.appointment.schedule.SlotPlanner;
import health.selam.hms.appointment.schedule.SlotPlanner.PlannedSlot;
import health.selam.hms.appointment.support.Workplace;
import health.selam.hms.appointment.support.Workplaces;
import health.selam.hms.common.audit.Audited;
import health.selam.hms.common.error.ConflictException;
import health.selam.hms.common.error.NotFoundException;
import health.selam.hms.common.outbox.OutboxRecorder;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Booking at the facility the user is working at.
 *
 * A booking must fall exactly on a slot of one of the doctor's sessions there,
 * in the future, for a patient the user's own access lets them open. The slot
 * is taken by inserting a row whose unique key is the doctor and start time,
 * so two desks booking the same slot at once cannot both succeed.
 */
@Service
public class AppointmentService {

    static final String AGGREGATE = "appointment";

    private final AppointmentStore appointments;
    private final ScheduleStore schedules;
    private final ScheduleService scheduleRules;
    private final References references;
    private final PatientDirectory patients;
    private final QueueService queue;
    private final Workplaces workplaces;
    private final OutboxRecorder outbox;
    private final Clock clock;
    private final FacilityReferences facilities;

    public AppointmentService(AppointmentStore appointments, ScheduleStore schedules, ScheduleService scheduleRules,
                              References references, PatientDirectory patients, QueueService queue,
                              Workplaces workplaces, OutboxRecorder outbox, Clock clock,
                              FacilityReferences facilities) {
        this.facilities = facilities;
        this.appointments = appointments;
        this.schedules = schedules;
        this.scheduleRules = scheduleRules;
        this.references = references;
        this.patients = patients;
        this.queue = queue;
        this.workplaces = workplaces;
        this.outbox = outbox;
        this.clock = clock;
    }

    public record AppointmentChanged(UUID appointmentId, UUID organizationId, UUID facilityId, UUID patientId,
                                     UUID doctorId, UUID departmentId, Instant start, Instant end, String status) {}

    /** One doctor's day at this facility: every slot of their sessions, free, booked or past. */
    @Transactional(readOnly = true)
    public DayView day(UUID doctorId, LocalDate date) {
        Workplace w = workplaces.current();
        StaffReference doctor = references.staff(w.organizationId(), doctorId)
                .orElseThrow(() -> new NotFoundException("DOCTOR_NOT_FOUND", "No such doctor."));
        List<PlannedSlot> planned = SlotPlanner.slots(
                schedules.ofDoctorOn(w.organizationId(), w.facilityId(), doctorId, date), date, w.zone());
        Instant from = date.atStartOfDay(w.zone()).toInstant();
        Instant to = date.plusDays(1).atStartOfDay(w.zone()).toInstant();
        Map<Instant, UUID> taken = new HashMap<>();
        for (Object[] row : appointments.takenSlots(doctorId, from, to)) {
            taken.put((Instant) row[0], (UUID) row[1]);
        }
        Instant now = Instant.now(clock);
        List<SlotView> slots = planned.stream().map(p -> new SlotView(p.start(), p.end(),
                taken.containsKey(p.start()) ? SlotState.BOOKED : p.start().isBefore(now) ? SlotState.PAST
                        : SlotState.FREE, p.departmentId(), p.room(), taken.get(p.start()))).toList();
        return new DayView(date, w.zone().getId(), doctorId, doctor.fullName(), slots);
    }

    /** Every appointment at this facility on a local date, optionally for one doctor. */
    @Transactional(readOnly = true)
    public List<AppointmentView> list(LocalDate date, UUID doctorId) {
        Workplace w = workplaces.current();
        Instant from = date.atStartOfDay(w.zone()).toInstant();
        Instant to = date.plusDays(1).atStartOfDay(w.zone()).toInstant();
        Map<UUID, String> names = new HashMap<>();
        return appointments.between(w.organizationId(), w.facilityId(), doctorId, from, to).stream()
                .map(a -> view(w, a, names)).toList();
    }

    /** The caller's own list, so a doctor sees their day without the desk's permission to book. */
    @Transactional(readOnly = true)
    public List<AppointmentView> mine(LocalDate date) {
        return list(date, workplaces.current().userId());
    }

    /** A patient's appointments from today on, at any facility of the organisation. */
    @Transactional(readOnly = true)
    public List<AppointmentView> ofPatient(UUID patientId) {
        Workplace w = workplaces.current();
        Instant from = LocalDate.now(clock.withZone(w.zone())).atStartOfDay(w.zone()).toInstant();
        Map<UUID, String> names = new HashMap<>();
        return appointments.ofPatient(w.organizationId(), patientId, from).stream().map(a -> view(w, a, names)).toList();
    }

    @Transactional(readOnly = true)
    public AppointmentView get(UUID appointmentId) {
        Workplace w = workplaces.current();
        return view(w, appointments.find(w.organizationId(), w.facilityId(), appointmentId).orElseThrow(
                () -> new NotFoundException("APPOINTMENT_NOT_FOUND", "No such appointment at this facility.")),
                new HashMap<>());
    }

    @Transactional
    @Audited(action = "APPOINTMENT_BOOK", resourceType = "appointment")
    public AppointmentView book(BookRequest r) {
        Workplace w = workplaces.open("Appointments cannot be booked there.");
        Slot slot = requireFreeSlot(w, r.doctorId(), r.start());
        patients.requireActive(r.patientId());
        if (appointments.patientBusy(w.organizationId(), r.patientId(), slot.planned.start(), slot.planned.end(), null)) {
            throw patientBusy();
        }
        Appointment a = new Appointment(UUID.randomUUID(), w.organizationId(), w.facilityId(), r.patientId(),
                r.doctorId(), slot.department.departmentId(), UUID.randomUUID(), slot.planned.scheduleId(), r.type(),
                slot.planned.start(), slot.planned.end(), Appointment.BOOKED, blankToNull(r.reason()), null,
                slot.planned.room(), null, null, null);
        if (!appointments.takeSlot(a.slotId(), a)) {
            throw slotTaken();
        }
        try {
            appointments.insert(a, w.userId(), Instant.now(clock));
        } catch (DuplicateKeyException e) {
            throw patientBusy();
        }
        published(a, "AppointmentBooked");
        return view(w, a, new HashMap<>());
    }

    @Transactional
    @Audited(action = "APPOINTMENT_RESCHEDULE", resourceType = "appointment")
    public AppointmentView reschedule(UUID appointmentId, UUID doctorId, Instant start) {
        Workplace w = workplaces.open("Appointments cannot be moved there.");
        Appointment a = load(w, appointmentId);
        requireBooked(a, "moved");
        UUID doctor = doctorId == null ? a.doctorId() : doctorId;
        if (doctor.equals(a.doctorId()) && start.equals(a.start())) {
            throw new ConflictException("SAME_SLOT", "That is the slot the appointment already has.");
        }
        Slot slot = requireFreeSlot(w, doctor, start);
        if (appointments.patientBusy(w.organizationId(), a.patientId(), slot.planned.start(), slot.planned.end(), a.id())) {
            throw patientBusy();
        }
        UUID newSlot = UUID.randomUUID();
        Appointment moved = new Appointment(a.id(), a.organizationId(), a.facilityId(), a.patientId(), doctor,
                slot.department.departmentId(), newSlot, slot.planned.scheduleId(), a.type(), slot.planned.start(),
                slot.planned.end(), a.status(), a.reason(), null, slot.planned.room(), null, null, null);
        if (!appointments.takeSlot(newSlot, moved)) {
            throw slotTaken();
        }
        try {
            appointments.move(a.id(), newSlot, moved.scheduleId(), doctor, moved.departmentId(), moved.room(),
                    moved.start(), moved.end(), w.userId(), Instant.now(clock));
        } catch (DuplicateKeyException e) {
            throw patientBusy();
        }
        if (a.slotId() != null) {
            appointments.releaseSlot(a.slotId());
        }
        published(moved, "AppointmentRescheduled");
        return view(w, moved, new HashMap<>());
    }

    /** Frees the slot for someone else. */
    @Transactional
    @Audited(action = "APPOINTMENT_CANCEL", resourceType = "appointment")
    public AppointmentView cancel(UUID appointmentId, String reason) {
        Workplace w = workplaces.current();
        Appointment a = load(w, appointmentId);
        requireBooked(a, "cancelled");
        Instant now = Instant.now(clock);
        appointments.setStatus(a.id(), Appointment.CANCELLED, reason.trim(), true, w.userId(), now);
        if (a.slotId() != null) {
            appointments.releaseSlot(a.slotId());
        }
        Appointment after = with(a, Appointment.CANCELLED);
        published(after, "AppointmentCancelled");
        return view(w, load(w, a.id()), new HashMap<>());
    }

    @Transactional
    @Audited(action = "APPOINTMENT_NO_SHOW", resourceType = "appointment")
    public AppointmentView noShow(UUID appointmentId) {
        Workplace w = workplaces.current();
        Appointment a = load(w, appointmentId);
        requireBooked(a, "marked as not attended");
        if (Instant.now(clock).isBefore(a.start())) {
            throw new ConflictException("NOT_YET_DUE", "The appointment has not started yet.");
        }
        appointments.setStatus(a.id(), Appointment.DID_NOT_ATTEND, null, false, w.userId(), Instant.now(clock));
        published(with(a, Appointment.DID_NOT_ATTEND), "AppointmentMissed");
        return view(w, load(w, a.id()), new HashMap<>());
    }

    /** The patient has arrived: the appointment is checked in and a ticket issued in its clinic's queue. */
    @Transactional
    @Audited(action = "APPOINTMENT_CHECK_IN", resourceType = "appointment")
    public AppointmentView checkIn(UUID appointmentId) {
        Workplace w = workplaces.open("Patients cannot be checked in there.");
        Appointment a = load(w, appointmentId);
        requireBooked(a, "checked in");
        LocalDate today = LocalDate.now(clock.withZone(w.zone()));
        LocalDate day = a.start().atZone(w.zone()).toLocalDate();
        if (!day.equals(today)) {
            throw new ConflictException("NOT_TODAY", "This appointment is for " + day + ". Patients are checked in "
                    + "on the day; book a new appointment or add the patient as a walk-in.");
        }
        appointments.setStatus(a.id(), Appointment.CHECKED_IN, null, false, w.userId(), Instant.now(clock));
        TicketView ticket = queue.issueForAppointment(w, a);
        published(with(a, Appointment.CHECKED_IN), "AppointmentCheckedIn");
        AppointmentView after = view(w, load(w, a.id()), new HashMap<>());
        return new AppointmentView(after.id(), after.patientId(), after.facilityId(), after.facilityName(),
                after.timeZone(), after.doctorId(), after.doctorName(), after.departmentId(), after.departmentName(),
                after.room(), after.type(), after.start(), after.end(), after.status(), after.reason(),
                after.cancelReason(), after.checkedInAt(), ticket.id(), ticket.number());
    }

    // ---------------------------------------------------------------------------------------------

    private record Slot(PlannedSlot planned, DepartmentReference department) {}

    private Slot requireFreeSlot(Workplace w, UUID doctorId, Instant start) {
        scheduleRules.requireBookableDoctor(w, doctorId);
        LocalDate date = start.atZone(w.zone()).toLocalDate();
        List<Schedule> sessions = schedules.ofDoctorOn(w.organizationId(), w.facilityId(), doctorId, date);
        PlannedSlot planned = SlotPlanner.slotAt(sessions, start, w.zone()).orElseThrow(() ->
                new ConflictException("SLOT_NOT_IN_SCHEDULE", "The doctor has no slot starting then at "
                        + w.facilityName() + "."));
        if (!planned.start().isAfter(Instant.now(clock))) {
            throw new ConflictException("SLOT_IN_PAST", "That slot has already started.");
        }
        DepartmentReference department = scheduleRules.requireOpenClinic(w, planned.departmentId());
        return new Slot(planned, department);
    }

    private Appointment load(Workplace w, UUID id) {
        return appointments.lock(w.organizationId(), w.facilityId(), id)
                .orElseThrow(() -> new NotFoundException("APPOINTMENT_NOT_FOUND", "No such appointment at this facility."));
    }

    private void published(Appointment a, String eventType) {
        outbox.record(AGGREGATE, a.id(), eventType, 1, new AppointmentChanged(a.id(), a.organizationId(),
                a.facilityId(), a.patientId(), a.doctorId(), a.departmentId(), a.start(), a.end(), a.status()));
    }

    private AppointmentView view(Workplace w, Appointment a, Map<UUID, String> names) {
        String doctor = names.computeIfAbsent(a.doctorId(), id -> references.staff(w.organizationId(), id)
                .map(StaffReference::fullName).orElse(null));
        String department = names.computeIfAbsent(a.departmentId(), id -> references.department(w.organizationId(), id)
                .map(DepartmentReference::name).orElse(null));
        String facilityName = w.facilityName();
        String zone = w.zone().getId();
        if (!a.facilityId().equals(w.facilityId())) {
            // A patient's appointments can be at another branch: show that branch's name and clock.
            var other = facilities.find(w.organizationId(), a.facilityId());
            facilityName = other.map(FacilityReference::name).orElse(null);
            zone = other.map(FacilityReference::timeZone).orElse(null);
        }
        return new AppointmentView(a.id(), a.patientId(), a.facilityId(), facilityName, zone, a.doctorId(), doctor,
                a.departmentId(), department, a.room(), a.type(), a.start(), a.end(), a.status(), a.reason(),
                a.cancelReason(), a.checkedInAt(), a.ticketId(), a.ticketNumber());
    }

    private static Appointment with(Appointment a, String status) {
        return new Appointment(a.id(), a.organizationId(), a.facilityId(), a.patientId(), a.doctorId(),
                a.departmentId(), a.slotId(), a.scheduleId(), a.type(), a.start(), a.end(), status, a.reason(),
                a.cancelReason(), a.room(), a.checkedInAt(), a.ticketId(), a.ticketNumber());
    }

    private static void requireBooked(Appointment a, String action) {
        if (!Appointment.BOOKED.equals(a.status())) {
            throw new ConflictException("APPOINTMENT_STATE", "This appointment is " + a.status().toLowerCase()
                    .replace('_', ' ') + " and cannot be " + action + ".");
        }
    }

    private static ConflictException slotTaken() {
        return new ConflictException("SLOT_TAKEN", "Someone has just booked that slot. Choose another.");
    }

    private static ConflictException patientBusy() {
        return new ConflictException("PATIENT_ALREADY_BOOKED", "The patient already has an appointment at that time.");
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
