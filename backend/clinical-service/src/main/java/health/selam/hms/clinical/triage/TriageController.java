package health.selam.hms.clinical.triage;

import health.selam.hms.clinical.triage.TriageDtos.RecordTriageRequest;
import health.selam.hms.clinical.triage.TriageDtos.TriageView;
import health.selam.hms.common.api.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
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
@RequestMapping("/api/v1/triage")
@Tag(name = "Triage", description = "The first assessment of a patient who has arrived")
public class TriageController {

    private static final String READ =
            "hasAnyAuthority('PERM_triage.record', 'PERM_encounter.document', 'PERM_queue.call')";

    private final TriageService triage;

    public TriageController(TriageService triage) {
        this.triage = triage;
    }

    @PostMapping
    @PreAuthorize("hasAuthority('PERM_triage.record')")
    @Operation(summary = "Record a triage assessment: complaint, vital signs and the level the nurse chose")
    public ResponseEntity<ApiResponse<TriageView>> record(@Valid @RequestBody RecordTriageRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(triage.record(request), "Triage recorded"));
    }

    @GetMapping
    @PreAuthorize(READ)
    @Operation(summary = "A patient's triage assessments at this facility, newest first")
    public ApiResponse<List<TriageView>> ofPatient(@RequestParam UUID patientId) {
        return ApiResponse.ok(triage.ofPatient(patientId));
    }

    @GetMapping("/{assessmentId}")
    @PreAuthorize(READ)
    public ApiResponse<TriageView> get(@PathVariable UUID assessmentId) {
        return ApiResponse.ok(triage.get(assessmentId));
    }
}
