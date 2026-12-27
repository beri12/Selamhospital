package health.selam.hms.clinical.plans;

import health.selam.hms.clinical.plans.PlanDtos.PlanSummary;
import health.selam.hms.clinical.plans.PlanDtos.PlanView;
import health.selam.hms.common.api.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/treatment-plans")
@Tag(name = "Treatment plans", description = "Goals, steps, progress and reviews across visits")
public class PlanController {

    private static final String SIGN = "PERM_encounter.sign";
    static final String DOCTOR = "hasAuthority('" + SIGN + "')";
    static final String TEAM = "hasAnyAuthority('PERM_encounter.document', '" + SIGN + "')";

    private final PlanService plans;

    public PlanController(PlanService plans) {
        this.plans = plans;
    }

    @GetMapping
    @PreAuthorize(TEAM)
    @Operation(summary = "A patient's plans here, active ones first")
    public ApiResponse<List<PlanSummary>> ofPatient(@RequestParam UUID patientId) {
        return ApiResponse.ok(plans.ofPatient(patientId));
    }

    @GetMapping("/mine")
    @PreAuthorize(DOCTOR)
    @Operation(summary = "The active plans the signed-in doctor leads, the earliest review first")
    public ApiResponse<List<PlanSummary>> mine() {
        return ApiResponse.ok(plans.mine());
    }

    @PostMapping
    @PreAuthorize(DOCTOR)
    public ResponseEntity<ApiResponse<PlanView>> start(@Valid @RequestBody PlanDtos.StartPlan r) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(plans.start(r), "Treatment plan started"));
    }

    @GetMapping("/{id}")
    @PreAuthorize(TEAM)
    public ApiResponse<PlanView> get(@PathVariable UUID id) {
        return ApiResponse.ok(plans.get(id));
    }

    @PostMapping("/{id}/goals")
    @PreAuthorize(DOCTOR)
    public ApiResponse<PlanView> addGoal(@PathVariable UUID id, @Valid @RequestBody PlanDtos.NewGoal r) {
        return ApiResponse.ok(plans.addGoal(id, r));
    }

    @PostMapping("/{id}/goals/{goalId}/settle")
    @PreAuthorize(DOCTOR)
    public ApiResponse<PlanView> settleGoal(@PathVariable UUID id, @PathVariable UUID goalId,
                                            @Valid @RequestBody PlanDtos.SettleGoal r) {
        return ApiResponse.ok(plans.settleGoal(id, goalId, r));
    }

    @PostMapping("/{id}/steps")
    @PreAuthorize(DOCTOR)
    public ApiResponse<PlanView> addStep(@PathVariable UUID id, @Valid @RequestBody PlanDtos.NewStep r) {
        return ApiResponse.ok(plans.addStep(id, r));
    }

    @PostMapping("/{id}/steps/{stepId}/settle")
    @PreAuthorize(TEAM)
    @Operation(summary = "Done by anyone in the team, or stopped by a doctor with a reason")
    public ApiResponse<PlanView> settleStep(@PathVariable UUID id, @PathVariable UUID stepId,
                                            @Valid @RequestBody PlanDtos.SettleStep r, Authentication who) {
        boolean doctor = who.getAuthorities().stream().anyMatch(a -> SIGN.equals(a.getAuthority()));
        return ApiResponse.ok(plans.settleStep(id, stepId, r, doctor));
    }

    @PostMapping("/{id}/progress")
    @PreAuthorize(TEAM)
    public ApiResponse<PlanView> progress(@PathVariable UUID id, @Valid @RequestBody PlanDtos.WriteNote r) {
        return ApiResponse.ok(plans.progress(id, r.note()));
    }

    @PostMapping("/{id}/review")
    @PreAuthorize(DOCTOR)
    public ApiResponse<PlanView> review(@PathVariable UUID id, @Valid @RequestBody PlanDtos.Review r) {
        return ApiResponse.ok(plans.review(id, r));
    }

    @PostMapping("/{id}/take-over")
    @PreAuthorize(DOCTOR)
    public ApiResponse<PlanView> takeOver(@PathVariable UUID id, @Valid @RequestBody PlanDtos.WriteNote r) {
        return ApiResponse.ok(plans.takeOver(id, r.note()));
    }

    @PostMapping("/{id}/close")
    @PreAuthorize(DOCTOR)
    public ApiResponse<PlanView> close(@PathVariable UUID id, @Valid @RequestBody PlanDtos.Close r) {
        return ApiResponse.ok(plans.close(id, r));
    }
}
