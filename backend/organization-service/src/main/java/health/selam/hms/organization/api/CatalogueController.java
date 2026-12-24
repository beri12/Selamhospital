package health.selam.hms.organization.api;

import health.selam.hms.common.api.ApiResponse;
import health.selam.hms.organization.api.OrganizationDtos.CreateServiceRequest;
import health.selam.hms.organization.api.OrganizationDtos.DecisionRequest;
import health.selam.hms.organization.api.OrganizationDtos.DraftTariffRequest;
import health.selam.hms.organization.api.OrganizationDtos.PriceView;
import health.selam.hms.organization.api.OrganizationDtos.ServiceView;
import health.selam.hms.organization.api.OrganizationDtos.TariffView;
import health.selam.hms.organization.domain.PayerCategory;
import health.selam.hms.organization.domain.RecordStatus;
import health.selam.hms.organization.domain.ServiceCategory;
import health.selam.hms.organization.domain.TariffStatus;
import health.selam.hms.organization.service.CatalogueService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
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
@RequestMapping("/api/v1/catalogue")
@Tag(name = "Catalogue", description = "Billable services and their approved prices")
public class CatalogueController {

    private static final String PRICING = "hasAnyAuthority('PERM_tariff.manage', 'PERM_billing.approve', 'PERM_billing.invoice')";

    private final CatalogueService catalogue;

    public CatalogueController(CatalogueService catalogue) {
        this.catalogue = catalogue;
    }

    @GetMapping("/services")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Billable services. Prices are read separately, by people who handle billing.")
    public ApiResponse<List<ServiceView>> services(@RequestParam(required = false) ServiceCategory category) {
        return ApiResponse.ok(catalogue.services(category));
    }

    @PostMapping("/services")
    @PreAuthorize("hasAuthority('PERM_tariff.manage')")
    public ResponseEntity<ApiResponse<ServiceView>> createService(@Valid @RequestBody CreateServiceRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok(catalogue.createService(request), "Service added to the catalogue"));
    }

    @PostMapping("/services/{serviceId}/deactivate")
    @PreAuthorize("hasAuthority('PERM_tariff.manage')")
    public ApiResponse<ServiceView> deactivateService(@PathVariable UUID serviceId) {
        return ApiResponse.ok(catalogue.setServiceStatus(serviceId, RecordStatus.INACTIVE), "Service deactivated");
    }

    @PostMapping("/services/{serviceId}/activate")
    @PreAuthorize("hasAuthority('PERM_tariff.manage')")
    public ApiResponse<ServiceView> activateService(@PathVariable UUID serviceId) {
        return ApiResponse.ok(catalogue.setServiceStatus(serviceId, RecordStatus.ACTIVE), "Service activated");
    }

    @GetMapping("/tariffs")
    @PreAuthorize(PRICING)
    @Operation(summary = "Tariffs of one service, or all tariffs in a status (for example DRAFT, awaiting approval)")
    public ApiResponse<List<TariffView>> tariffs(@RequestParam(required = false) UUID serviceId,
                                                 @RequestParam(required = false) TariffStatus status) {
        return ApiResponse.ok(catalogue.tariffs(serviceId, status));
    }

    @PostMapping("/tariffs")
    @PreAuthorize("hasAuthority('PERM_tariff.manage')")
    @Operation(summary = "Draft a price. It takes effect only once someone else approves it.")
    public ResponseEntity<ApiResponse<TariffView>> draft(@Valid @RequestBody DraftTariffRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok(catalogue.draft(request), "Tariff drafted. It needs approval."));
    }

    @PostMapping("/tariffs/{tariffId}/approve")
    @PreAuthorize("hasAuthority('PERM_billing.approve')")
    @Operation(summary = "Approve a drafted price. The person who drafted it cannot approve it.")
    public ApiResponse<TariffView> approve(@PathVariable UUID tariffId) {
        return ApiResponse.ok(catalogue.approve(tariffId), "Tariff approved");
    }

    @PostMapping("/tariffs/{tariffId}/reject")
    @PreAuthorize("hasAuthority('PERM_billing.approve')")
    public ApiResponse<TariffView> reject(@PathVariable UUID tariffId, @Valid @RequestBody DecisionRequest request) {
        return ApiResponse.ok(catalogue.reject(tariffId, request.note()), "Tariff rejected");
    }

    @GetMapping("/price")
    @PreAuthorize(PRICING)
    @Operation(summary = "The approved price in force for a service on a day")
    public ApiResponse<PriceView> price(@RequestParam String serviceCode,
                                        @RequestParam(required = false) UUID facilityId,
                                        @RequestParam(defaultValue = "CASH") PayerCategory payerCategory,
                                        @RequestParam(required = false)
                                        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate on) {
        return ApiResponse.ok(catalogue.price(serviceCode, facilityId, payerCategory, on));
    }
}
