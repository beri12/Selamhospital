package health.selam.hms.appointment.queue;

import health.selam.hms.appointment.api.AppointmentDtos.BoardView;
import health.selam.hms.appointment.api.AppointmentDtos.TicketView;
import health.selam.hms.appointment.booking.Appointment;
import health.selam.hms.appointment.booking.AppointmentStore;
import health.selam.hms.common.patient.PatientDirectory;
import health.selam.hms.appointment.reference.DepartmentReference;
import health.selam.hms.appointment.reference.References;
import health.selam.hms.appointment.reference.StaffReference;
import health.selam.hms.appointment.schedule.ScheduleService;
import health.selam.hms.appointment.support.Workplace;
import health.selam.hms.appointment.support.Workplaces;
import health.selam.hms.common.audit.Audited;
import health.selam.hms.common.error.ConflictException;
import health.selam.hms.common.error.NotFoundException;
import health.selam.hms.common.facility.FacilityReference;
import health.selam.hms.common.facility.FacilityReferences;
import health.selam.hms.common.outbox.OutboxRecorder;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * Each clinic has one queue a day, at its facility's local date. A ticket is
 * issued at check-in or for a walk-in. The board orders waiting patients by
 * triage level, then arrival. A clinician calls the next patient, sees them
 * and finishes, and the appointment follows: called into the room is "in
 * consultation", finished is "completed", and a patient who left before being
 * seen is recorded as not attending.
 */
@Service
public class QueueService {

    static final String AGGREGATE = "queue";

    private final QueueStore queues;
    private final AppointmentStore appointments;
    private final References references;
    private final ScheduleService schedules;
    private final PatientDirectory patients;
    private final Workplaces workplaces;
    private final QueueNotifier notifier;
    private final OutboxRecorder outbox;
    private final Clock clock;
    private final FacilityReferences facilities;

    private static final Logger log = LoggerFactory.getLogger(QueueService.class);

    public QueueService(QueueStore queues, AppointmentStore appointments, References references,
                        ScheduleService schedules, PatientDirectory patients, Workplaces workplaces,
                        QueueNotifier notifier, OutboxRecorder outbox, Clock clock, FacilityReferences facilities) {
        this.facilities = facilities;
        this.queues = queues;
        this.appointments = appointments;
        this.references = references;
        this.schedules = schedules;
        this.patients = patients;
        this.workplaces = workplaces;
        this.notifier = notifier;
        this.outbox = outbox;
        this.clock = clock;
    }

    public record TicketChanged(UUID ticketId, UUID organizationId, UUID facilityId, UUID departmentId,
                                UUID patientId, UUID appointmentId, String number, String status, String triageLevel) {}

    @Transactional(readOnly = true)
    public BoardView board(UUID departmentId) {
        Workplace w = workplaces.current();
        DepartmentReference d = department(w, departmentId);
        LocalDate today = LocalDate.now(clock.withZone(w.zone()));
        Optional<UUID> queue = queues.existingQueue(w.facilityId(), departmentId, today);
        if (queue.isEmpty()) {
            return new BoardView(departmentId, d.name(), today, w.zone().getId(), List.of(), 0);
        }
        Map<UUID, String> doctors = new HashMap<>();
        List<TicketView> tickets = queues.active(queue.get()).stream().map(t -> view(w, t, doctors)).toList();
        return new BoardView(departmentId, d.name(), today, w.zone().getId(), tickets, queues.served(queue.get()));
    }

    /** Opens a live feed of changes to one clinic's queue. */
    public SseEmitter stream(UUID departmentId) {
        Workplace w = workplaces.current();
        department(w, departmentId);
        return notifier.subscribe(w.facilityId(), departmentId);
    }

    @Transactional
    @Audited(action = "QUEUE_WALK_IN", resourceType = "queue_ticket")
    public TicketView walkIn(UUID departmentId, UUID patientId) {
        Workplace w = workplaces.open("Patients cannot be queued there.");
        DepartmentReference d = schedules.requireOpenClinic(w, departmentId);
        patients.requireActive(patientId);
        return issue(w, d, patientId, null);
    }

    /** The ticket for an appointment being checked in. Called inside the check-in transaction. */
    public TicketView issueForAppointment(Workplace w, Appointment a) {
        DepartmentReference d = schedules.requireOpenClinic(w, a.departmentId());
        return issue(w, d, a.patientId(), a.id());
    }

    @Transactional
    @Audited(action = "QUEUE_CALL_NEXT", resourceType = "queue_ticket")
    public TicketView callNext(UUID departmentId, String room) {
        Workplace w = workplaces.current();
        department(w, departmentId);
        LocalDate today = LocalDate.now(clock.withZone(w.zone()));
        UUID queue = queues.existingQueue(w.facilityId(), departmentId, today).orElseThrow(QueueService::empty);
        Ticket next = queues.lockNextWaiting(queue).orElseThrow(QueueService::empty);
        return call(w, next, room);
    }

    @Transactional
    @Audited(action = "QUEUE_CALL", resourceType = "queue_ticket")
    public TicketView call(UUID ticketId, String room) {
        Workplace w = workplaces.current();
        Ticket t = today(w, ticketId);
        require(t, "called", Ticket.WAITING, Ticket.CALLED);
        return call(w, t, room);
    }

    @Transactional
    @Audited(action = "QUEUE_START", resourceType = "queue_ticket")
    public TicketView start(UUID ticketId) {
        Workplace w = workplaces.current();
        Ticket t = today(w, ticketId);
        require(t, "seen", Ticket.CALLED);
        return change(w, t, Ticket.IN_ROOM, Appointment.IN_CONSULTATION);
    }

    @Transactional
    @Audited(action = "QUEUE_COMPLETE", resourceType = "queue_ticket")
    public TicketView complete(UUID ticketId) {
        Workplace w = workplaces.current();
        Ticket t = today(w, ticketId);
        require(t, "finished", Ticket.IN_ROOM);
        return change(w, t, Ticket.SERVED, Appointment.COMPLETED);
    }

    /** The patient left before being seen. */
    @Transactional
    @Audited(action = "QUEUE_ABANDON", resourceType = "queue_ticket")
    public TicketView abandon(UUID ticketId) {
        Workplace w = workplaces.current();
        Ticket t = today(w, ticketId);
        require(t, "marked as left", Ticket.WAITING, Ticket.CALLED);
        return change(w, t, Ticket.ABANDONED, Appointment.DID_NOT_ATTEND);
    }

    /** A triage assessment from the clinical service, for the queue to follow. */
    public record TriageRecorded(UUID assessmentId, UUID organizationId, UUID facilityId, UUID patientId,
                                 UUID ticketId, String level, Instant assessedAt) {}

    /**
     * Moves the ticket the assessment was recorded against to the nurse's level.
     * Ignored, and said so in the log, when the ticket is not that patient's,
     * is from another day, the patient is already in the room or gone, or a
     * newer assessment already set the level. The assessment itself stays in
     * the clinical record whatever happens here.
     */
    @Transactional
    public boolean applyTriage(TriageRecorded r) {
        if (r.ticketId() == null) {
            return false;
        }
        Ticket t = queues.lock(r.organizationId(), r.facilityId(), r.ticketId()).orElse(null);
        if (t == null || !t.patientId().equals(r.patientId())) {
            log.warn("Triage {} names ticket {}, which is not that patient's at that facility; queue not changed",
                    r.assessmentId(), r.ticketId());
            return false;
        }
        ZoneId zone = facilities.find(r.organizationId(), r.facilityId()).map(FacilityReference::timeZone)
                .map(ZoneId::of).orElse(null);
        if (zone == null || !t.queueDate().equals(r.assessedAt().atZone(zone).toLocalDate())
                || !(Ticket.WAITING.equals(t.status()) || Ticket.CALLED.equals(t.status()))) {
            log.info("Triage {} arrived for ticket {} ({}, {}); queue not changed", r.assessmentId(), t.number(),
                    t.status(), t.queueDate());
            return false;
        }
        if (!queues.setTriage(t.id(), r.level(), r.assessmentId(), r.assessedAt())) {
            log.info("Triage {} for ticket {} is older than the level it has", r.assessmentId(), t.number());
            return false;
        }
        Ticket after = new Ticket(t.id(), t.queueId(), t.facilityId(), t.departmentId(), t.queueDate(), t.patientId(),
                t.appointmentId(), t.number(), r.level(), t.status(), t.issuedAt(), t.calledAt(), t.room());
        outbox.record(AGGREGATE, t.id(), "QueueTicketTriaged", 1, new TicketChanged(t.id(), r.organizationId(),
                r.facilityId(), t.departmentId(), t.patientId(), t.appointmentId(), t.number(), t.status(),
                r.level()), r.organizationId(), r.facilityId());
        notifier.changed(r.facilityId(), t.departmentId());
        return true;
    }

    // ---------------------------------------------------------------------------------------------

    private TicketView issue(Workplace w, DepartmentReference d, UUID patientId, UUID appointmentId) {
        Instant now = Instant.now(clock);
        LocalDate today = LocalDate.now(clock.withZone(w.zone()));
        UUID queue = queues.queue(w.organizationId(), w.facilityId(), d.departmentId(), today, prefix(d.code()));
        String number = queues.nextNumber(queue);
        UUID id = UUID.randomUUID();
        try {
            queues.insert(id, queue, w.organizationId(), patientId, appointmentId, number, w.userId(), now);
        } catch (DuplicateKeyException e) {
            throw new ConflictException("PATIENT_ALREADY_QUEUED", "This patient is already in the " + d.name()
                    + " queue today.");
        }
        Ticket t = new Ticket(id, queue, w.facilityId(), d.departmentId(), today, patientId, appointmentId, number,
                null, Ticket.WAITING, now, null, null);
        published(w, t, "QueueTicketIssued");
        return view(w, t, new HashMap<>());
    }

    private TicketView call(Workplace w, Ticket t, String room) {
        Instant now = Instant.now(clock);
        String where = room != null && !room.isBlank() ? room.trim()
                : t.appointmentId() == null ? null
                : appointments.find(w.organizationId(), w.facilityId(), t.appointmentId()).map(Appointment::room)
                        .orElse(null);
        queues.call(t.id(), where, w.userId(), now);
        Ticket after = new Ticket(t.id(), t.queueId(), t.facilityId(), t.departmentId(), t.queueDate(), t.patientId(),
                t.appointmentId(), t.number(), t.triageLevel(), Ticket.CALLED, t.issuedAt(), now, where);
        published(w, after, "QueueTicketCalled");
        return view(w, after, new HashMap<>());
    }

    private TicketView change(Workplace w, Ticket t, String status, String appointmentStatus) {
        Instant now = Instant.now(clock);
        queues.setStatus(t.id(), status, now);
        if (t.appointmentId() != null) {
            appointments.setStatus(t.appointmentId(), appointmentStatus, null, false, w.userId(), now);
        }
        Ticket after = new Ticket(t.id(), t.queueId(), t.facilityId(), t.departmentId(), t.queueDate(), t.patientId(),
                t.appointmentId(), t.number(), t.triageLevel(), status, t.issuedAt(), t.calledAt(), t.room());
        published(w, after, switch (status) {
            case Ticket.IN_ROOM -> "QueueTicketStarted";
            case Ticket.SERVED -> "QueueTicketServed";
            default -> "QueueTicketAbandoned";
        });
        return view(w, after, new HashMap<>());
    }

    private void published(Workplace w, Ticket t, String eventType) {
        outbox.record(AGGREGATE, t.id(), eventType, 1, new TicketChanged(t.id(), w.organizationId(), w.facilityId(),
                t.departmentId(), t.patientId(), t.appointmentId(), t.number(), t.status(), t.triageLevel()));
        notifier.changed(w.facilityId(), t.departmentId());
    }

    /** A ticket of today's queue at this facility. Yesterday's tickets are history, not a queue. */
    private Ticket today(Workplace w, UUID ticketId) {
        Ticket t = queues.lock(w.organizationId(), w.facilityId(), ticketId)
                .orElseThrow(() -> new NotFoundException("TICKET_NOT_FOUND", "No such ticket at this facility."));
        if (!t.queueDate().equals(LocalDate.now(clock.withZone(w.zone())))) {
            throw new ConflictException("TICKET_EXPIRED", "Ticket " + t.number() + " was for " + t.queueDate()
                    + ". Queue the patient again today.");
        }
        return t;
    }

    private DepartmentReference department(Workplace w, UUID departmentId) {
        return references.department(w.organizationId(), departmentId)
                .filter(d -> d.facilityId().equals(w.facilityId()))
                .orElseThrow(() -> new NotFoundException("DEPARTMENT_NOT_FOUND",
                        "That department is not one of " + w.facilityName() + "'s."));
    }

    private TicketView view(Workplace w, Ticket t, Map<UUID, String> doctors) {
        Appointment a = t.appointmentId() == null ? null
                : appointments.find(w.organizationId(), w.facilityId(), t.appointmentId()).orElse(null);
        String doctor = a == null ? null : doctors.computeIfAbsent(a.doctorId(), id ->
                references.staff(w.organizationId(), id).map(StaffReference::fullName).orElse(null));
        return new TicketView(t.id(), t.number(), t.patientId(), t.appointmentId(), t.triageLevel(), t.status(),
                t.issuedAt(), t.calledAt(), t.room(), a == null ? null : a.start(), doctor);
    }

    private static void require(Ticket t, String action, String... allowed) {
        for (String s : allowed) {
            if (s.equals(t.status())) {
                return;
            }
        }
        throw new ConflictException("TICKET_STATE", "Ticket " + t.number() + " is " + t.status().toLowerCase()
                .replace('_', ' ') + " and cannot be " + action + ".");
    }

    private static ConflictException empty() {
        return new ConflictException("QUEUE_EMPTY", "No one is waiting.");
    }

    /** OPD-GEN becomes OPDGEN, cut to six characters: the queues table holds six. */
    static String prefix(String departmentCode) {
        String p = departmentCode.toUpperCase().replaceAll("[^A-Z0-9]", "");
        if (p.isEmpty()) {
            p = "Q";
        }
        return p.length() > 6 ? p.substring(0, 6) : p;
    }
}
