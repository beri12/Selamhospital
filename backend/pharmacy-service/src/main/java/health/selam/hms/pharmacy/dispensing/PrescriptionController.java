package health.selam.hms.pharmacy.dispensing;

import health.selam.hms.common.api.ApiResponse;
import health.selam.hms.pharmacy.dispensing.DispensingDtos.DispenseRequest;
import health.selam.hms.pharmacy.dispensing.DispensingDtos.PrescriptionView;
import health.selam.hms.pharmacy.dispensing.DispensingDtos.QueueEntry;
import health.selam.hms.pharmacy.dispensing.DispensingDtos.RejectRequest;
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
@RequestMapping("/api/v1/pharmacy/prescriptions")
@Tag(name = "Dispensing", description = "Prescriptions from consultations, verified and dispensed")
public class PrescriptionController {

    private static final String DISPENSE = "hasAuthority('PERM_pharmacy.dispense')";
    private static final String CLINICAL = "hasAnyAuthority('PERM_pharmacy.dispense', 'PERM_prescription.write', "
            + "'PERM_encounter.document')";

    private final DispensingService service;

    public PrescriptionController(DispensingService service) {
        this.service = service;
    }

    @GetMapping
    @PreAuthorize(DISPENSE)
    public ApiResponse<List<QueueEntry>> queue(@RequestParam(defaultValue = "true") boolean open) {
        return ApiResponse.ok(service.queue(open));
    }

    /** The consultation's prescription; empty when nothing has been prescribed. */
    @GetMapping("/by-encounter/{encounterId}")
    @PreAuthorize(CLINICAL)
    public ApiResponse<PrescriptionView> ofEncounter(@PathVariable UUID encounterId) {
        return ApiResponse.ok(service.ofEncounter(encounterId).orElse(null));
    }

    @GetMapping("/{id}")
    @PreAuthorize(DISPENSE)
    public ApiResponse<PrescriptionView> get(@PathVariable UUID id) {
        return ApiResponse.ok(service.get(id));
    }

    @PostMapping("/{id}/items/{itemId}/verify")
    @PreAuthorize(DISPENSE)
    public ApiResponse<PrescriptionView> verify(@PathVariable UUID id, @PathVariable UUID itemId) {
        return ApiResponse.ok(service.verify(id, itemId), "Item verified");
    }

    @PostMapping("/{id}/items/{itemId}/reject")
    @PreAuthorize(DISPENSE)
    public ApiResponse<PrescriptionView> reject(@PathVariable UUID id, @PathVariable UUID itemId,
                                                @Valid @RequestBody RejectRequest request) {
        return ApiResponse.ok(service.reject(id, itemId, request.reason()), "Item rejected");
    }

    @PostMapping("/{id}/dispense")
    @PreAuthorize(DISPENSE)
    public ApiResponse<PrescriptionView> dispense(@PathVariable UUID id, @Valid @RequestBody DispenseRequest request) {
        return ApiResponse.ok(service.dispense(id, request), "Dispensed");
    }
}
