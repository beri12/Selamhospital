package health.selam.hms.clinical.access;

import health.selam.hms.common.api.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/care-access")
@Tag(name = "Care access", description = "Care relationship and break-glass")
public class CareAccessController {

    static final String CLINICAL = "hasAnyAuthority('PERM_encounter.document', 'PERM_encounter.sign', 'PERM_triage.record')";
    static final String REVIEW = "hasAuthority('PERM_access.review')";

    public record OpenRequest(@NotBlank @Size(min = 20, max = 1000) String reason) {}

    public record ReviewRequest(@NotBlank @Pattern(regexp = "APPROPRIATE|INAPPROPRIATE") String outcome,
                                @Size(max = 1000) String note) {}

    private final CareAccess access;
    private final BreakGlassService breakGlass;

    public CareAccessController(CareAccess access, BreakGlassService breakGlass) {
        this.access = access;
        this.breakGlass = breakGlass;
    }

    @GetMapping("/patients/{patientId}")
    @PreAuthorize(CLINICAL)
    @Operation(summary = "Whether the signed-in user may read this patient's record here, and why")
    public ApiResponse<CareAccess.Status> status(@PathVariable UUID patientId) {
        return ApiResponse.ok(access.status(patientId));
    }

    @PostMapping("/patients/{patientId}/break-glass")
    @PreAuthorize(CLINICAL)
    @Operation(summary = "Open the record in an emergency, for sixty minutes, with a reason that is reviewed")
    public ResponseEntity<ApiResponse<BreakGlassService.GrantView>> open(@PathVariable UUID patientId,
                                                                        @Valid @RequestBody OpenRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(breakGlass.open(patientId, request.reason()),
                "Emergency access open for sixty minutes. It will be reviewed."));
    }

    @GetMapping("/break-glass")
    @PreAuthorize(REVIEW)
    @Operation(summary = "Emergency accesses in the organisation, those waiting for review first")
    public ApiResponse<List<BreakGlassService.GrantView>> list(@RequestParam(defaultValue = "true") boolean unreviewed) {
        return ApiResponse.ok(breakGlass.list(unreviewed));
    }

    @PostMapping("/break-glass/{grantId}/review")
    @PreAuthorize(REVIEW)
    public ApiResponse<BreakGlassService.GrantView> review(@PathVariable UUID grantId,
                                                          @Valid @RequestBody ReviewRequest request) {
        return ApiResponse.ok(breakGlass.review(grantId, request.outcome(), request.note()), "Review recorded");
    }
}
