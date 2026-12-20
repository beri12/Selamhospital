package health.selam.hms.clinical.nursing;

import health.selam.hms.clinical.nursing.NursingDtos.AdministrationView;
import health.selam.hms.clinical.nursing.NursingDtos.Inpatient;
import health.selam.hms.clinical.nursing.NursingDtos.MarLine;
import health.selam.hms.clinical.nursing.NursingDtos.ObservationView;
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
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/nursing")
@Tag(name = "Nursing", description = "Ward observations and the medication administration record")
public class NursingController {

    static final String OBSERVE = "hasAuthority('PERM_observation.record')";
    static final String ADMINISTER = "hasAuthority('PERM_medication.administer')";
    static final String READ = "hasAnyAuthority('PERM_observation.record', 'PERM_medication.administer', "
            + "'PERM_encounter.document')";

    private final NursingService nursing;

    public NursingController(NursingService nursing) {
        this.nursing = nursing;
    }

    @GetMapping("/inpatients")
    @PreAuthorize(READ)
    @Operation(summary = "Admitted patients here, the highest early warning score first")
    public ApiResponse<List<Inpatient>> inpatients() {
        return ApiResponse.ok(nursing.inpatients());
    }

    @GetMapping("/patients/{patientId}/observations")
    @PreAuthorize(READ)
    @Operation(summary = "The last seven days' observations, newest first")
    public ApiResponse<List<ObservationView>> chart(@PathVariable UUID patientId) {
        return ApiResponse.ok(nursing.chart(patientId));
    }

    @PostMapping("/patients/{patientId}/observations")
    @PreAuthorize(OBSERVE)
    public ResponseEntity<ApiResponse<ObservationView>> record(@PathVariable UUID patientId,
                                                               @Valid @RequestBody NursingDtos.ObservationRequest r) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(nursing.record(patientId, r),
                "Observations recorded"));
    }

    @PostMapping("/observations/{id}/entered-in-error")
    @PreAuthorize(OBSERVE)
    public ApiResponse<ObservationView> observationInError(@PathVariable UUID id,
                                                           @Valid @RequestBody NursingDtos.ErrorRequest r) {
        return ApiResponse.ok(nursing.observationInError(id, r.reason()));
    }

    @GetMapping("/patients/{patientId}/medications")
    @PreAuthorize(READ)
    @Operation(summary = "The medication administration record: active orders of this stay, and what was given")
    public ApiResponse<List<MarLine>> mar(@PathVariable UUID patientId) {
        return ApiResponse.ok(nursing.mar(patientId));
    }

    @PostMapping("/patients/{patientId}/administrations")
    @PreAuthorize(ADMINISTER)
    @Operation(summary = "Record a dose given or not given; the same idempotency key is the same dose")
    public ResponseEntity<ApiResponse<AdministrationView>> administer(@PathVariable UUID patientId,
                                                                      @Valid @RequestBody NursingDtos.AdministrationRequest r) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(nursing.administer(patientId, r),
                "Recorded"));
    }

    @PostMapping("/administrations/{id}/witness")
    @PreAuthorize(ADMINISTER)
    @Operation(summary = "A second nurse confirms a controlled dose")
    public ApiResponse<AdministrationView> witness(@PathVariable UUID id) {
        return ApiResponse.ok(nursing.witness(id), "Witnessed");
    }

    @PostMapping("/administrations/{id}/entered-in-error")
    @PreAuthorize(ADMINISTER)
    public ApiResponse<AdministrationView> administrationInError(@PathVariable UUID id,
                                                                 @Valid @RequestBody NursingDtos.ErrorRequest r) {
        return ApiResponse.ok(nursing.administrationInError(id, r.reason()));
    }
}
