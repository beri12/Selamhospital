package health.selam.hms.notification.task;

import health.selam.hms.common.audit.Audited;
import health.selam.hms.common.error.AccessDeniedDomainException;
import health.selam.hms.common.error.ConflictException;
import health.selam.hms.common.error.DomainException;
import health.selam.hms.common.error.NotFoundException;
import health.selam.hms.common.facility.FacilityReferences;
import health.selam.hms.common.patient.PatientDirectory;
import health.selam.hms.common.tenant.TenantContext;
import health.selam.hms.notification.staff.Colleagues;
import health.selam.hms.notification.task.TaskDtos.TaskDetail;
import health.selam.hms.notification.task.TaskDtos.TaskView;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Tasks between the staff of one branch: for one person, or for a role, where
 * whoever takes it first has it. Only the person who has a task finishes it;
 * its author may give it to someone else or cancel it. Orders, prescriptions
 * and doses are not tasks: they stay with the services that check them.
 */
@Service
public class TaskService {

    private static final Duration KEPT_IN_LIST = Duration.ofDays(30);

    private record Assignee(UUID id, String role, String label) {}

    private final TaskStore store;
    private final Colleagues colleagues;
    private final FacilityReferences facilities;
    private final PatientDirectory patients;
    private final Clock clock;

    public TaskService(TaskStore store, Colleagues colleagues, FacilityReferences facilities, PatientDirectory patients,
                       Clock clock) {
        this.store = store;
        this.colleagues = colleagues;
        this.facilities = facilities;
        this.patients = patients;
        this.clock = clock;
    }

    @Transactional
    public List<TaskView> list(String view) {
        TenantContext.Principal p = colleagues.me();
        UUID org = p.organizationId();
        UUID here = p.facilityId();
        return switch (view) {
            case "mine" -> store.assignedTo(org, here, p.userId());
            case "team" -> store.waitingFor(org, here, p.roles());
            case "sent" -> store.createdBy(org, here, p.userId());
            case "finished" -> store.closedSince(org, here, p.userId(), now().minus(KEPT_IN_LIST));
            default -> throw new DomainException("UNKNOWN_VIEW", "Ask for mine, team, sent or finished.", HttpStatus.BAD_REQUEST);
        };
    }

    @Transactional
    public TaskDetail detail(UUID id) {
        TenantContext.Principal p = colleagues.me();
        TaskView t = store.find(p.organizationId(), p.facilityId(), id).filter(x -> concerns(p, x)).orElseThrow(TaskService::none);
        return new TaskDetail(t, store.history(id));
    }

    @Transactional
    @Audited(action = "TASK_CREATE", resourceType = "task")
    public TaskView create(TaskDtos.CreateRequest r) {
        TenantContext.Principal p = colleagues.meAtOpenBranch("Tasks cannot be given there.");
        Assignee to = assignee(p, r.assigneeId(), r.assigneeRole());
        Instant due = r.dueAt() == null ? null : instant(p, r.dueAt());
        if (due != null && !due.isAfter(now())) {
            throw new DomainException("DUE_IN_THE_PAST", "The due time has already passed.", HttpStatus.BAD_REQUEST);
        }
        if (r.patientId() != null) {
            patients.requireVisible(r.patientId());
        }
        TaskView t = new TaskView(UUID.randomUUID(), r.title().trim(), blank(r.details()), r.priority(), due, r.patientId(),
                to.id(), null, to.role(), "OPEN", p.userId(), Colleagues.name(), now(), null, null, null);
        store.insert(p.organizationId(), p.facilityId(), t);
        store.event(t.id(), "CREATED", p.userId(), Colleagues.name(), to.label(), null, now());
        return again(p, t.id());
    }

    @Transactional
    @Audited(action = "TASK_TAKE", resourceType = "task")
    public TaskView take(UUID id) {
        TenantContext.Principal p = colleagues.me();
        TaskView t = open(p, id);
        if (t.assigneeId() != null) {
            throw new ConflictException("TASK_TAKEN", p.userId().equals(t.assigneeId()) ? "You already have this task."
                    : t.assigneeName() + " already has this task.");
        }
        if (!p.roles().contains(t.assigneeRole())) {
            throw new AccessDeniedDomainException("This task is for another role.");
        }
        store.assign(id, p.userId(), t.assigneeRole());
        store.event(id, "TAKEN", p.userId(), Colleagues.name(), null, null, now());
        return again(p, id);
    }

    /** By its author, or by the person who has it, who says why. */
    @Transactional
    @Audited(action = "TASK_REASSIGN", resourceType = "task")
    public TaskView assign(UUID id, TaskDtos.AssignRequest r) {
        TenantContext.Principal p = colleagues.me();
        TaskView t = open(p, id);
        boolean author = p.userId().equals(t.createdBy());
        if (!author && !p.userId().equals(t.assigneeId())) {
            throw new AccessDeniedDomainException("Only the person who has this task, or who wrote it, can hand it over.");
        }
        if (!author && blank(r.note()) == null) {
            throw new DomainException("REASON_REQUIRED", "Say why you are handing it over.", HttpStatus.BAD_REQUEST);
        }
        Assignee to = assignee(p, r.assigneeId(), r.assigneeRole());
        if (to.id() != null && to.id().equals(t.assigneeId())) {
            throw new ConflictException("SAME_ASSIGNEE", to.label() + " already has this task.");
        }
        store.assign(id, to.id(), to.role());
        store.event(id, "REASSIGNED", p.userId(), Colleagues.name(), to.label(), blank(r.note()), now());
        return again(p, id);
    }

    @Transactional
    @Audited(action = "TASK_COMPLETE", resourceType = "task")
    public TaskView complete(UUID id, TaskDtos.CompleteRequest r) {
        TenantContext.Principal p = colleagues.me();
        TaskView t = open(p, id);
        if (!p.userId().equals(t.assigneeId())) {
            throw t.assigneeId() == null
                    ? new ConflictException("TASK_NOT_TAKEN", "Take the task first, so others see that you have it.")
                    : new AccessDeniedDomainException("Only the person who has this task can finish it.");
        }
        return close(p, id, "DONE", blank(r.note()));
    }

    @Transactional
    @Audited(action = "TASK_CANCEL", resourceType = "task")
    public TaskView cancel(UUID id, TaskDtos.CancelRequest r) {
        TenantContext.Principal p = colleagues.me();
        if (!p.userId().equals(open(p, id).createdBy())) {
            throw new AccessDeniedDomainException("Only the person who wrote this task can cancel it.");
        }
        return close(p, id, "CANCELLED", r.reason().trim());
    }

    private TaskView close(TenantContext.Principal p, UUID id, String status, String note) {
        store.close(id, status, Colleagues.name(), note, now());
        store.event(id, status, p.userId(), Colleagues.name(), null, note, now());
        return again(p, id);
    }

    private TaskView open(TenantContext.Principal p, UUID id) {
        TaskView t = store.lock(p.organizationId(), p.facilityId(), id).filter(x -> concerns(p, x)).orElseThrow(TaskService::none);
        if (!"OPEN".equals(t.status())) {
            throw new ConflictException("TASK_CLOSED", "This task was already " + ("DONE".equals(t.status()) ? "done" : "cancelled")
                    + " by " + t.closedByName() + ".");
        }
        return t;
    }

    /** Its author, the person who has it, and the role it was given to. For anyone else it does not exist. */
    private static boolean concerns(TenantContext.Principal p, TaskView t) {
        return p.userId().equals(t.createdBy()) || p.userId().equals(t.assigneeId())
                || (t.assigneeRole() != null && p.roles().contains(t.assigneeRole()));
    }

    private Assignee assignee(TenantContext.Principal p, UUID userId, String role) {
        String wanted = blank(role);
        if ((userId == null) == (wanted == null)) {
            throw new DomainException("ASSIGNEE_REQUIRED", "Choose one person or one role.", HttpStatus.BAD_REQUEST);
        }
        if (userId != null) {
            return new Assignee(userId, null, colleagues.requireHere(p, Set.of(userId)).get(0).fullName());
        }
        if (colleagues.here(p).stream().noneMatch(c -> c.roles().contains(wanted))) {
            throw new ConflictException("NOBODY_IN_ROLE", "Nobody at this branch has that role, so nobody would see the task.");
        }
        return new Assignee(null, wanted, wanted);
    }

    private Instant instant(TenantContext.Principal p, LocalDateTime local) {
        String zone = facilities.find(p.organizationId(), p.facilityId()).map(f -> f.timeZone()).orElse(null);
        if (zone == null) {
            throw new ConflictException("FACILITY_TIME_ZONE_UNKNOWN", "The time zone of this branch is not known here yet, "
                    + "so a due time cannot be set. Ask an administrator to save the facility again.");
        }
        return local.atZone(ZoneId.of(zone)).toInstant();
    }

    private TaskView again(TenantContext.Principal p, UUID id) {
        return store.find(p.organizationId(), p.facilityId(), id).orElseThrow(TaskService::none);
    }

    private static NotFoundException none() {
        return new NotFoundException("TASK_NOT_FOUND", "No such task here.");
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
