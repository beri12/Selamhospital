package health.selam.hms.laboratory.api;

import health.selam.hms.common.api.ApiResponse;
import health.selam.hms.laboratory.domain.LabResult;
import health.selam.hms.laboratory.domain.LabSample;
import health.selam.hms.laboratory.service.LaboratoryService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/lab")
@Tag(name = "Laboratory", description = "Samples, results and verification")
public class LaboratoryController {

    public record CollectRequest(@NotBlank String barcode) {}

    public record ResultEntryRequest(
            @NotBlank String analyteCode,
            @NotBlank String analyteName,
            BigDecimal value,
            String textValue,
            String unit,
            String source) {}

    public record CriticalCallRequest(@NotBlank String calledTo) {}

    public record ResultView(UUID id, String analyteCode, String analyteName, BigDecimal value,
                             String textValue, String unit, String abnormalFlag, String status) {

        static ResultView from(LabResult r) {
            return new ResultView(r.getId(), r.getAnalyteCode(), r.getAnalyteName(), r.getNumericValue(),
                    r.getTextValue(), r.getUnit(), r.getAbnormalFlag(), r.getStatus());
        }
    }

    private final LaboratoryService service;

    public LaboratoryController(LaboratoryService service) {
        this.service = service;
    }

    @PostMapping("/samples/collect")
    @PreAuthorize("hasAnyRole('LAB_TECHNICIAN', 'NURSE')")
    @Operation(summary = "Mark a sample as collected by scanning its barcode")
    public ApiResponse<String> collect(@Valid @RequestBody CollectRequest request) {
        LabSample sample = service.collect(request.barcode());
        return ApiResponse.ok(sample.getStatus(), "Sample collected");
    }

    @PostMapping("/orders/{labOrderId}/results")
    @PreAuthorize("hasRole('LAB_TECHNICIAN')")
    @Operation(summary = "Enter a result, manually or from an analyser adapter")
    public ApiResponse<ResultView> enterResult(@PathVariable UUID labOrderId,
                                               @Valid @RequestBody ResultEntryRequest request) {
        LabResult result = service.enterResult(labOrderId, request.analyteCode(), request.analyteName(),
                request.value(), request.textValue(), request.unit(),
                request.source() == null ? "MANUAL" : request.source());
        return ApiResponse.ok(ResultView.from(result));
    }

    @GetMapping("/orders/{labOrderId}/results")
    @PreAuthorize("isAuthenticated()")
    public ApiResponse<List<ResultView>> results(@PathVariable UUID labOrderId) {
        return ApiResponse.ok(service.resultsFor(labOrderId).stream().map(ResultView::from).toList());
    }

    @PostMapping("/results/{resultId}/critical-call")
    @PreAuthorize("hasRole('LAB_TECHNICIAN')")
    @Operation(summary = "Record that the ordering clinician was told about a panic value")
    public ApiResponse<ResultView> recordCall(@PathVariable UUID resultId,
                                              @Valid @RequestBody CriticalCallRequest request) {
        return ApiResponse.ok(ResultView.from(service.recordCriticalCall(resultId, request.calledTo())),
                "Call recorded");
    }

    @PostMapping("/results/{resultId}/verify")
    @PreAuthorize("hasAnyRole('LAB_TECHNICIAN', 'PATHOLOGIST')")
    @Operation(summary = "Verify and release a result to the clinician")
    public ApiResponse<ResultView> verify(@PathVariable UUID resultId) {
        return ApiResponse.ok(ResultView.from(service.verify(resultId)), "Result released");
    }
}
