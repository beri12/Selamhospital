package health.selam.hms.bff.api;

import health.selam.hms.bff.dto.MobileDtos;
import health.selam.hms.bff.service.HomeSummaryService;
import health.selam.hms.common.api.ApiResponse;
import health.selam.hms.common.tenant.TenantContext;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

/**
 * Screen shaped endpoints. One call, one screen.
 *
 * A patient endpoint resolves the patient from the token, never from a path
 * parameter, so there is no identifier for a client to change.
 */
@RestController
@RequestMapping("/mobile/v1")
@Tag(name = "Mobile", description = "Screen shaped endpoints for the Flutter applications")
public class MobileController {

    private final HomeSummaryService homeSummary;

    public MobileController(HomeSummaryService homeSummary) {
        this.homeSummary = homeSummary;
    }

    @GetMapping("/home-summary")
    @PreAuthorize("hasRole('PATIENT')")
    @Operation(summary = "Everything the patient home screen renders, in one response")
    public Mono<ApiResponse<MobileDtos.HomeSummary>> home() {
        UUID patientId = TenantContext.require().userId();
        return homeSummary.forPatient(patientId).map(ApiResponse::ok);
    }
}
