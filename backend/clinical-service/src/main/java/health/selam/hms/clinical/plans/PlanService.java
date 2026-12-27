package health.selam.hms.clinical.plans;

import health.selam.hms.clinical.access.CareAccess;
import health.selam.hms.clinical.plans.PlanDtos.Close;
import health.selam.hms.clinical.plans.PlanDtos.NewGoal;
import health.selam.hms.clinical.plans.PlanDtos.NewStep;
import health.selam.hms.clinical.plans.PlanDtos.PlanSummary;
import health.selam.hms.clinical.plans.PlanDtos.PlanView;
import health.selam.hms.clinical.plans.PlanDtos.Review;
import health.selam.hms.clinical.plans.PlanDtos.SettleGoal;
import health.selam.hms.clinical.plans.PlanDtos.SettleStep;
import health.selam.hms.clinical.plans.PlanDtos.StartPlan;
import health.selam.hms.clinical.plans.PlanDtos.StepResult;
import health.selam.hms.clinical.plans.PlanStore.PlanRow;
import health.selam.hms.common.audit.Audited;
import health.selam.hms.common.error.AccessDeniedDomainException;
import health.selam.hms.common.error.ConflictException;
import health.selam.hms.common.error.DomainException;
import health.selam.hms.common.error.NotFoundException;
import health.selam.hms.common.facility.FacilityReference;
import health.selam.hms.common.facility.FacilityReferences;
import health.selam.hms.common.outbox.OutboxRecorder;
import health.selam.hms.common.patient.PatientDirectory;
import health.selam.hms.common.tenant.TenantContext;
import health.selam.hms.common.tenant.Workplace;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Treatment plans at the facility the user works at. Doctors of the care team
 * write the plan; nurses of the team add progress and mark steps done. One
 * doctor leads it, reviews are due on a date, and only the lead closes it.
 *
 * The lead may open their own active plan when the patient is not attending,
 * to follow it up. That opens the plan alone, not the rest of the record.
 */
@Service
public class PlanService {

    static final String AGGREGATE = "clinical";
    static final int MOST_ITEMS = 50;

    private final PlanStore store;
    private final CareAccess care;
    private final PatientDirectory patients;
    private final FacilityReferences facilities;
    private final OutboxRecorder outbox;
    private final Clock clock;

    public PlanService(PlanStore store, CareAccess care, PatientDirectory patients, FacilityReferences facilities,
                       OutboxRecorder outbox, Clock clock) {
        this.store = store;
        this.care = care;
        this.patients = patients;
        this.facilities = facilities;
        this.outbox = outbox;
        this.clock = clock;
    }

    @Transactional
    @Audited(action = "TREATMENT_PLAN_START", resourceType = "treatment_plan")
    public PlanView start(StartPlan r) {
        TenantContext.Principal p = Workplace.require();
        facilities.requireOpen(p.organizationId(), p.facilityId(), "Treatment plans cannot be started there.");
        patients.requireActive(r.patientId());
        care.require(r.patientId());
        reviewDate(p, r.reviewOn());
        if (r.encounterId() != null
                && !store.encounterFits(p.organizationId(), p.facilityId(), r.patientId(), r.encounterId())) {
            throw bad("ENCOUNTER_MISMATCH", "That consultation is not this patient's here, or it was cancelled.");
        }
        UUID id = UUID.randomUUID();
        Instant now = clock.instant();
        String problem = r.problem().trim();
        try {
            store.insert(id, p.organizationId(), p.facilityId(), r.patientId(), r.encounterId(), problem, r.reviewOn(),
                    p.userId(), Workplace.signedInName(), now);
        } catch (DuplicateKeyException e) {
            throw new ConflictException("PLAN_EXISTS", "This patient already has an active plan for that problem here. "
                    + "Open it and change it instead.");
        }
        r.goals().forEach(g -> store.addGoal(id, g));
        r.steps().forEach(s -> store.addStep(id, s));
        entry(p, id, "STARTED", problem, null, r.reviewOn());
        publish(p, id, r.patientId(), "TreatmentPlanStarted", "ACTIVE");
        return store.view(id);
    }

    /** The signed-in doctor's own active plans, the earliest review first. */
    @Transactional(readOnly = true)
    public List<PlanSummary> mine() {
        TenantContext.Principal p = Workplace.require();
        return store.ledBy(p.organizationId(), p.facilityId(), p.userId());
    }

    @Transactional(readOnly = true)
    @Audited(action = "TREATMENT_PLAN_LIST", resourceType = "patient")
    public List<PlanSummary> ofPatient(UUID patientId) {
        TenantContext.Principal p = Workplace.require();
        patients.requireVisible(patientId);
        care.require(patientId);
        return store.ofPatient(p.organizationId(), p.facilityId(), patientId);
    }

    @Transactional(readOnly = true)
    @Audited(action = "TREATMENT_PLAN_READ", resourceType = "treatment_plan")
    public PlanView get(UUID id) {
        TenantContext.Principal p = Workplace.require();
        PlanRow plan = store.find(p.organizationId(), p.facilityId(), id).orElseThrow(PlanService::notFound);
        allowed(p, plan);
        return store.view(id);
    }

    @Transactional
    @Audited(action = "TREATMENT_PLAN_GOAL_ADD", resourceType = "treatment_plan")
    public PlanView addGoal(UUID id, NewGoal g) {
        TenantContext.Principal p = Workplace.require();
        change(p, id);
        room(store.view(id).goals().size());
        store.addGoal(id, g);
        entry(p, id, "GOAL_ADDED", g.description().trim(), null, null);
        return store.view(id);
    }

    @Transactional
    @Audited(action = "TREATMENT_PLAN_STEP_ADD", resourceType = "treatment_plan")
    public PlanView addStep(UUID id, NewStep s) {
        TenantContext.Principal p = Workplace.require();
        change(p, id);
        room(store.view(id).steps().size());
        store.addStep(id, s);
        entry(p, id, "STEP_ADDED", s.description().trim(), null, null);
        return store.view(id);
    }

    @Transactional
    @Audited(action = "TREATMENT_PLAN_GOAL_SETTLE", resourceType = "treatment_plan")
    public PlanView settleGoal(UUID id, UUID goalId, SettleGoal r) {
        TenantContext.Principal p = Workplace.require();
        change(p, id);
        var goal = store.goal(id, goalId)
                .orElseThrow(() -> new NotFoundException("GOAL_NOT_FOUND", "No such goal in this plan."));
        settleOnce(goal.settledAt(), "goal", goal.settledByName());
        if (r.result() != PlanDtos.GoalResult.MET) {
            reason(r.note());
        }
        store.settleGoal(goalId, r.result().name(), Workplace.signedInName(), clock.instant());
        entry(p, id, "GOAL_" + r.result().name(), goal.description(), r.note(), null);
        return store.view(id);
    }

    /** Anyone in the team marks a step done. Stopping one changes the plan, so it takes a doctor. */
    @Transactional
    @Audited(action = "TREATMENT_PLAN_STEP_SETTLE", resourceType = "treatment_plan")
    public PlanView settleStep(UUID id, UUID stepId, SettleStep r, boolean doctor) {
        TenantContext.Principal p = Workplace.require();
        change(p, id);
        var step = store.step(id, stepId)
                .orElseThrow(() -> new NotFoundException("STEP_NOT_FOUND", "No such step in this plan."));
        settleOnce(step.settledAt(), "step", step.settledByName());
        if (r.result() == StepResult.STOPPED) {
            if (!doctor) {
                throw new AccessDeniedDomainException("Only a doctor can stop a step of the plan.");
            }
            reason(r.note());
        }
        store.settleStep(stepId, r.result().name(), Workplace.signedInName(), clock.instant());
        entry(p, id, "STEP_" + r.result().name(), step.description(), r.note(), null);
        return store.view(id);
    }

    @Transactional
    @Audited(action = "TREATMENT_PLAN_PROGRESS", resourceType = "treatment_plan")
    public PlanView progress(UUID id, String note) {
        TenantContext.Principal p = Workplace.require();
        change(p, id);
        entry(p, id, "PROGRESS", null, note, null);
        return store.view(id);
    }

    @Transactional
    @Audited(action = "TREATMENT_PLAN_REVIEW", resourceType = "treatment_plan")
    public PlanView review(UUID id, Review r) {
        TenantContext.Principal p = Workplace.require();
        PlanRow plan = change(p, id);
        reviewDate(p, r.nextReviewOn());
        store.reviewOn(id, r.nextReviewOn());
        entry(p, id, "REVIEWED", null, r.note(), r.nextReviewOn());
        publish(p, id, plan.patientId(), "TreatmentPlanReviewed", "ACTIVE");
        return store.view(id);
    }

    /** Another doctor of the care team becomes the lead, such as when the first has left. */
    @Transactional
    @Audited(action = "TREATMENT_PLAN_TAKE_OVER", resourceType = "treatment_plan")
    public PlanView takeOver(UUID id, String note) {
        TenantContext.Principal p = Workplace.require();
        PlanRow plan = change(p, id);
        if (plan.leadId().equals(p.userId())) {
            throw new ConflictException("ALREADY_LEAD", "You already lead this plan.");
        }
        String before = store.view(id).leadName();
        store.lead(id, p.userId(), Workplace.signedInName());
        entry(p, id, "TAKEN_OVER", before, note, null);
        return store.view(id);
    }

    @Transactional
    @Audited(action = "TREATMENT_PLAN_CLOSE", resourceType = "treatment_plan")
    public PlanView close(UUID id, Close r) {
        TenantContext.Principal p = Workplace.require();
        PlanRow plan = change(p, id);
        if (!plan.leadId().equals(p.userId())) {
            throw new AccessDeniedDomainException("Only the doctor who leads the plan closes it. Take it over first.");
        }
        PlanView now = store.view(id);
        if (r.result() == PlanDtos.CloseResult.COMPLETED
                && now.goals().stream().anyMatch(g -> "OPEN".equals(g.status()))) {
            throw new ConflictException("GOALS_OPEN", "Say of each goal whether it was met before completing the plan.");
        }
        entry(p, id, r.result().name(), plan.problem(), r.outcome(), null);
        store.close(id, r.result().name(), r.outcome().trim(), p.userId(), Workplace.signedInName(), clock.instant());
        publish(p, id, plan.patientId(), "TreatmentPlanClosed", r.result().name());
        return store.view(id);
    }

    // ----- helpers

    private PlanRow change(TenantContext.Principal p, UUID id) {
        PlanRow plan = store.lock(p.organizationId(), p.facilityId(), id).orElseThrow(PlanService::notFound);
        allowed(p, plan);
        if (!plan.active()) {
            throw new ConflictException("PLAN_CLOSED", "This plan is closed. Start a new one to continue treatment.");
        }
        return plan;
    }

    private void allowed(TenantContext.Principal p, PlanRow plan) {
        patients.requireVisible(plan.patientId());
        if (!(plan.active() && plan.leadId().equals(p.userId()))) {
            care.require(plan.patientId());
        }
    }

    private void reviewDate(TenantContext.Principal p, LocalDate date) {
        FacilityReference f = facilities.find(p.organizationId(), p.facilityId())
                .filter(x -> x.timeZone() != null)
                .orElseThrow(() -> new ConflictException("FACILITY_TIME_ZONE_UNKNOWN",
                        "The time zone of this branch is not known here yet. Try again shortly."));
        LocalDate today = clock.instant().atZone(ZoneId.of(f.timeZone())).toLocalDate();
        if (date.isBefore(today)) {
            throw bad("REVIEW_IN_THE_PAST", "The next review cannot be before today.");
        }
        if (date.isAfter(today.plusYears(1))) {
            throw bad("REVIEW_TOO_FAR", "Review the plan at least once a year.");
        }
    }

    private void entry(TenantContext.Principal p, UUID plan, String action, String subject, String note,
                       LocalDate reviewOn) {
        store.entry(plan, action, subject, note, reviewOn, p.userId(), Workplace.signedInName(), clock.instant());
    }

    /** Identifiers and status only: no problem, goal or note leaves in an event. */
    private void publish(TenantContext.Principal p, UUID id, UUID patient, String type, String status) {
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("planId", id.toString());
        event.put("organizationId", p.organizationId().toString());
        event.put("facilityId", p.facilityId().toString());
        event.put("patientId", patient.toString());
        event.put("status", status);
        outbox.record(AGGREGATE, id, type, 1, event, p.organizationId(), p.facilityId());
    }

    private static void room(int have) {
        if (have >= MOST_ITEMS) {
            throw new ConflictException("PLAN_FULL", "This plan is full. Close it and start a new one.");
        }
    }

    private static void settleOnce(Instant settledAt, String what, String by) {
        if (settledAt != null) {
            throw new ConflictException("ALREADY_SETTLED", "This " + what + " was already settled"
                    + (by == null ? "." : " by " + by + "."));
        }
    }

    private static void reason(String note) {
        if (note == null || note.isBlank()) {
            throw bad("REASON_REQUIRED", "Say why.");
        }
    }

    private static NotFoundException notFound() {
        return new NotFoundException("PLAN_NOT_FOUND", "No such treatment plan here.");
    }

    private static DomainException bad(String code, String message) {
        return new DomainException(code, message, HttpStatus.BAD_REQUEST);
    }
}
