package health.selam.hms.clinical.api;

import health.selam.hms.clinical.dto.ClinicalDtos;
import health.selam.hms.clinical.service.EncounterService;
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
@RequestMapping("/api/v1/encounters")
@Tag(name = "Clinical", description = "Encounters, notes, vitals, diagnoses and orders")
public class EncounterController {

    private final EncounterService service;

    public EncounterController(EncounterService service) {
        this.service = service;
    }

    @PostMapping
    @PreAuthorize("hasAnyRole('DOCTOR', 'NURSE')")
    @Operation(summary = "Start an encounter")
    public ResponseEntity<ApiResponse<ClinicalDtos.EncounterResponse>> start(
            @Valid @RequestBody ClinicalDtos.StartEncounterRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok(service.start(request), "Encounter started"));
    }

    @GetMapping("/{encounterId}")
    @PreAuthorize("isAuthenticated()")
    public ApiResponse<ClinicalDtos.EncounterResponse> findById(@PathVariable UUID encounterId) {
        return ApiResponse.ok(service.findById(encounterId));
    }

    @PostMapping("/{encounterId}/notes")
    @PreAuthorize("hasAnyRole('DOCTOR', 'NURSE')")
    @Operation(summary = "Add a clinical note. Editing a saved note creates a new version.")
    public ApiResponse<ClinicalDtos.EncounterResponse> addNote(
            @PathVariable UUID encounterId, @Valid @RequestBody ClinicalDtos.AddNoteRequest request) {
        return ApiResponse.ok(service.addNote(encounterId, request), "Note saved");
    }

    @PostMapping("/{encounterId}/vitals")
    @PreAuthorize("hasAnyRole('DOCTOR', 'NURSE')")
    @Operation(summary = "Record one vital sign, flagged against the reference band")
    public ApiResponse<ClinicalDtos.VitalResponse> recordVital(
            @PathVariable UUID encounterId, @Valid @RequestBody ClinicalDtos.RecordVitalRequest request) {
        return ApiResponse.ok(service.recordVital(encounterId, request));
    }

    @GetMapping("/{encounterId}/vitals")
    @PreAuthorize("isAuthenticated()")
    public ApiResponse<List<ClinicalDtos.VitalResponse>> vitals(@PathVariable UUID encounterId) {
        return ApiResponse.ok(service.vitalsFor(encounterId));
    }

    @PostMapping("/{encounterId}/diagnoses")
    @PreAuthorize("hasRole('DOCTOR')")
    public ApiResponse<Void> addDiagnosis(@PathVariable UUID encounterId,
                                          @Valid @RequestBody ClinicalDtos.AddDiagnosisRequest request) {
        service.addDiagnosis(encounterId, request);
        return ApiResponse.ok(null, "Diagnosis recorded");
    }

    @PostMapping("/{encounterId}/orders")
    @PreAuthorize("hasRole('DOCTOR')")
    @Operation(summary = "Place a laboratory, imaging, medication or procedure order")
    public ApiResponse<ClinicalDtos.OrderResponse> placeOrder(
            @PathVariable UUID encounterId, @Valid @RequestBody ClinicalDtos.PlaceOrderRequest request) {
        return ApiResponse.ok(service.placeOrder(encounterId, request), "Order placed");
    }

    @GetMapping("/{encounterId}/orders")
    @PreAuthorize("isAuthenticated()")
    public ApiResponse<List<ClinicalDtos.OrderResponse>> orders(@PathVariable UUID encounterId) {
        return ApiResponse.ok(service.ordersFor(encounterId));
    }

    @PostMapping("/{encounterId}/sign")
    @PreAuthorize("hasRole('DOCTOR')")
    @Operation(summary = "Sign and close the encounter")
    public ApiResponse<ClinicalDtos.EncounterResponse> sign(
            @PathVariable UUID encounterId, @Valid @RequestBody ClinicalDtos.SignEncounterRequest request) {
        return ApiResponse.ok(service.sign(encounterId), "Encounter signed");
    }
}
