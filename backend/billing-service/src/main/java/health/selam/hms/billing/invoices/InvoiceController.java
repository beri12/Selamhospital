package health.selam.hms.billing.invoices;

import health.selam.hms.billing.invoices.InvoiceDtos.AddChargeRequest;
import health.selam.hms.billing.invoices.InvoiceDtos.DeferRequest;
import health.selam.hms.billing.invoices.InvoiceDtos.InvoiceSummary;
import health.selam.hms.billing.invoices.InvoiceDtos.InvoiceView;
import health.selam.hms.billing.invoices.InvoiceDtos.OpenInvoiceRequest;
import health.selam.hms.billing.invoices.InvoiceDtos.PricedService;
import health.selam.hms.common.api.ApiResponse;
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
@RequestMapping("/api/v1/billing")
@Tag(name = "Invoices", description = "Charges priced from approved tariffs, gathered on an invoice per visit")
public class InvoiceController {

    static final String BILLING = "hasAnyAuthority('PERM_billing.invoice', 'PERM_billing.collect')";

    private final InvoiceService service;

    public InvoiceController(InvoiceService service) {
        this.service = service;
    }

    /** Services with an approved cash price today at this facility. */
    @GetMapping("/services")
    @PreAuthorize(BILLING)
    public ApiResponse<List<PricedService>> services() {
        return ApiResponse.ok(service.services());
    }

    /** status: OPEN, ISSUED, PART_PAID, PAID, or UNPAID for issued and part paid. */
    @GetMapping("/invoices")
    @PreAuthorize(BILLING)
    public ApiResponse<List<InvoiceSummary>> list(@RequestParam(required = false) String status,
                                                  @RequestParam(required = false) UUID patientId) {
        return ApiResponse.ok(service.list(status, patientId));
    }

    @GetMapping("/invoices/{id}")
    @PreAuthorize(BILLING)
    public ApiResponse<InvoiceView> get(@PathVariable UUID id) {
        return ApiResponse.ok(service.get(id));
    }

    @PostMapping("/invoices")
    @PreAuthorize(BILLING)
    public ApiResponse<InvoiceView> open(@Valid @RequestBody OpenInvoiceRequest request) {
        return ApiResponse.ok(service.open(request), "Invoice open");
    }

    @PostMapping("/invoices/{id}/charges")
    @PreAuthorize(BILLING)
    public ApiResponse<InvoiceView> addCharge(@PathVariable UUID id, @Valid @RequestBody AddChargeRequest request) {
        return ApiResponse.ok(service.addCharge(id, request), "Charge added");
    }

    @PostMapping("/invoices/{id}/issue")
    @PreAuthorize(BILLING)
    public ApiResponse<InvoiceView> issue(@PathVariable UUID id) {
        return ApiResponse.ok(service.issue(id), "Invoice issued");
    }

    /** Releases the invoice's medicines before payment, with a reason. Not for cashiers: billing.approve. */
    @PostMapping("/invoices/{id}/defer")
    @PreAuthorize("hasAuthority('PERM_billing.approve')")
    public ApiResponse<InvoiceView> defer(@PathVariable UUID id, @Valid @RequestBody DeferRequest request) {
        return ApiResponse.ok(service.defer(id, request.reason()), "Payment deferred; the medicines are released");
    }
}
