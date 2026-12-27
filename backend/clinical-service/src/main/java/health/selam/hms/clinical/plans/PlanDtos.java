package health.selam.hms.clinical.plans;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class PlanDtos {

    public enum StepKind { TREATMENT, MONITORING, THERAPY, EDUCATION, REFERRAL, OTHER }

    /** Who carries a step out. */
    public enum ByWhom { DOCTOR, NURSE, PATIENT, OTHER }

    public enum GoalResult { MET, NOT_MET, DROPPED }

    public enum StepResult { DONE, STOPPED }

    public enum CloseResult { COMPLETED, STOPPED }

    public record NewGoal(@NotBlank @Size(max = 300) String description, LocalDate targetOn) {}

    public record NewStep(@NotNull StepKind kind, @NotBlank @Size(max = 300) String description,
                          @Size(max = 120) String howOften, @NotNull ByWhom byWhom) {}

    public record StartPlan(@NotNull UUID patientId, UUID encounterId, @NotBlank @Size(max = 200) String problem,
                            @NotNull LocalDate reviewOn,
                            @NotEmpty @Size(max = 20) List<@NotNull @Valid NewGoal> goals,
                            @NotEmpty @Size(max = 20) List<@NotNull @Valid NewStep> steps) {}

    public record SettleGoal(@NotNull GoalResult result, @Size(max = 2000) String note) {}

    public record SettleStep(@NotNull StepResult result, @Size(max = 2000) String note) {}

    public record WriteNote(@NotBlank @Size(max = 2000) String note) {}

    public record Review(@NotBlank @Size(max = 2000) String note, @NotNull LocalDate nextReviewOn) {}

    public record Close(@NotNull CloseResult result, @NotBlank @Size(max = 2000) String outcome) {}

    public record GoalView(UUID id, String description, LocalDate targetOn, String status, String settledByName,
                           Instant settledAt) {}

    public record StepView(UUID id, String kind, String description, String howOften, String byWhom, String status,
                           String settledByName, Instant settledAt) {}

    /** What was done, to what, with the writer's words. {@code reviewOn} is the review date a review set. */
    public record EntryView(String action, String subject, String note, LocalDate reviewOn, String byName,
                            Instant at) {}

    public record PlanSummary(UUID id, UUID patientId, String problem, String status, UUID leadId, String leadName,
                              LocalDate reviewOn, Instant startedAt, Instant closedAt, int goals, int goalsMet) {}

    public record PlanView(UUID id, UUID patientId, UUID encounterId, String problem, String status, UUID leadId,
                           String leadName, LocalDate reviewOn, String startedByName, Instant startedAt,
                           String closedByName, Instant closedAt, String outcome, List<GoalView> goals,
                           List<StepView> steps, List<EntryView> entries) {}

    private PlanDtos() {}
}
