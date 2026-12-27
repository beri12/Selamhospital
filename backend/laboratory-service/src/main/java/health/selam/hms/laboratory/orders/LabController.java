package health.selam.hms.laboratory.orders;

import health.selam.hms.common.api.ApiResponse;
import health.selam.hms.laboratory.analysers.AnalyserDtos.OrderReadings;
import health.selam.hms.laboratory.orders.LabDtos.CriticalCallRequest;
import health.selam.hms.laboratory.orders.LabDtos.EnterResultsRequest;
import health.selam.hms.laboratory.orders.LabDtos.OrderView;
import health.selam.hms.laboratory.orders.LabDtos.ReceiveRequest;
import health.selam.hms.laboratory.orders.LabDtos.RejectRequest;
import health.selam.hms.laboratory.orders.LabDtos.ReviewRow;
import health.selam.hms.laboratory.orders.LabDtos.WorklistRow;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/lab")
@Tag(name = "Laboratory", description = "Specimens, results, verification and the doctor's review")
public class LabController {

    private static final String LAB = "hasAnyAuthority('PERM_lab.collect', 'PERM_lab.process', 'PERM_lab.verify')";
    private static final String READ = "hasAnyAuthority('PERM_lab.collect', 'PERM_lab.process', 'PERM_lab.verify', "
            + "'PERM_order.place', 'PERM_encounter.document')";
    private static final String PROCESS = "hasAuthority('PERM_lab.process')";
    private static final String CALL = "hasAnyAuthority('PERM_lab.process', 'PERM_lab.verify')";

    private final LabService service;

    public LabController(LabService service) {
        this.service = service;
    }

    /** Orders at one step: collect, receive, enter, verify, or released (the last two days). */
    @GetMapping("/worklist")
    @PreAuthorize(LAB)
    public ApiResponse<List<WorklistRow>> worklist(@RequestParam String stage) {
        return ApiResponse.ok(service.worklist(stage));
    }

    @GetMapping("/orders")
    @PreAuthorize(READ)
    public ApiResponse<List<OrderView>> list(@RequestParam(required = false) UUID encounterId,
                                             @RequestParam(required = false) UUID patientId) {
        return ApiResponse.ok(service.list(encounterId, patientId));
    }

    /** Released results of the caller's own orders that no doctor has reviewed since, most urgent first. */
    @GetMapping("/orders/to-review")
    @PreAuthorize("hasAuthority('PERM_order.place')")
    public ApiResponse<List<ReviewRow>> toReview() {
        return ApiResponse.ok(service.toReview());
    }

    @GetMapping("/orders/{id}")
    @PreAuthorize(READ)
    public ApiResponse<OrderView> get(@PathVariable UUID id) {
        return ApiResponse.ok(service.get(id));
    }

    @GetMapping("/orders/{id}/analyser-readings")
    @PreAuthorize(PROCESS)
    public ApiResponse<OrderReadings> analyserReadings(@PathVariable UUID id) {
        return ApiResponse.ok(service.analyserReadings(id));
    }

    @PostMapping("/orders/{id}/collect")
    @PreAuthorize("hasAuthority('PERM_lab.collect')")
    public ApiResponse<OrderView> collect(@PathVariable UUID id) {
        return ApiResponse.ok(service.collect(id), "Specimen collected");
    }

    @PostMapping("/specimens/receive")
    @PreAuthorize(PROCESS)
    public ApiResponse<OrderView> receive(@Valid @RequestBody ReceiveRequest request) {
        return ApiResponse.ok(service.receiveSpecimen(request.barcode()), "Specimen received");
    }

    @PostMapping("/orders/{id}/reject-specimen")
    @PreAuthorize(PROCESS)
    public ApiResponse<OrderView> reject(@PathVariable UUID id, @Valid @RequestBody RejectRequest request) {
        return ApiResponse.ok(service.rejectSpecimen(id, request.reason()), "Specimen rejected");
    }

    @PostMapping("/orders/{id}/results")
    @PreAuthorize(PROCESS)
    public ApiResponse<OrderView> enter(@PathVariable UUID id, @Valid @RequestBody EnterResultsRequest request) {
        return ApiResponse.ok(service.enter(id, request), "Results entered");
    }

    @PostMapping("/orders/{id}/critical-call")
    @PreAuthorize(CALL)
    public ApiResponse<OrderView> criticalCall(@PathVariable UUID id, @Valid @RequestBody CriticalCallRequest request) {
        return ApiResponse.ok(service.recordCriticalCall(id, request), "Call recorded");
    }

    @PostMapping("/orders/{id}/verify")
    @PreAuthorize("hasAuthority('PERM_lab.verify')")
    public ApiResponse<OrderView> verify(@PathVariable UUID id) {
        return ApiResponse.ok(service.verify(id), "Results released");
    }

    @PostMapping("/orders/{id}/review")
    @PreAuthorize("hasAuthority('PERM_order.place')")
    public ApiResponse<OrderView> review(@PathVariable UUID id) {
        return ApiResponse.ok(service.review(id), "Review recorded");
    }
}
