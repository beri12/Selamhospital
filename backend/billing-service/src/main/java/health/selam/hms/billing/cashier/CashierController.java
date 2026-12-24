package health.selam.hms.billing.cashier;

import health.selam.hms.billing.cashier.CashierDtos.CloseShiftRequest;
import health.selam.hms.billing.cashier.CashierDtos.OpenShiftRequest;
import health.selam.hms.billing.cashier.CashierDtos.PaymentRequest;
import health.selam.hms.billing.cashier.CashierDtos.ReceiptView;
import health.selam.hms.billing.cashier.CashierDtos.ShiftReport;
import health.selam.hms.billing.cashier.CashierDtos.ShiftView;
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
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/billing")
@Tag(name = "Cashier", description = "Shifts, payments and receipts at the counter")
public class CashierController {

    private static final String COLLECT = "hasAuthority('PERM_billing.collect')";
    private static final String SHIFTS = "hasAnyAuthority('PERM_billing.collect', 'PERM_billing.approve')";
    private static final String RECEIPTS = "hasAnyAuthority('PERM_billing.collect', 'PERM_billing.invoice')";

    private final CashierService service;

    public CashierController(CashierService service) {
        this.service = service;
    }

    /** The signed-in cashier's open shift here; empty when none is open. */
    @GetMapping("/shifts/current")
    @PreAuthorize(COLLECT)
    public ApiResponse<ShiftView> current() {
        return ApiResponse.ok(service.currentShift().orElse(null));
    }

    @GetMapping("/shifts")
    @PreAuthorize("hasAuthority('PERM_billing.approve')")
    public ApiResponse<List<ShiftView>> recent() {
        return ApiResponse.ok(service.recentShifts());
    }

    @PostMapping("/shifts")
    @PreAuthorize(COLLECT)
    public ApiResponse<ShiftView> open(@Valid @RequestBody OpenShiftRequest request) {
        return ApiResponse.ok(service.openShift(request), "Shift open");
    }

    @GetMapping("/shifts/{id}")
    @PreAuthorize(SHIFTS)
    public ApiResponse<ShiftReport> report(@PathVariable UUID id) {
        return ApiResponse.ok(service.report(id));
    }

    @PostMapping("/shifts/{id}/close")
    @PreAuthorize(SHIFTS)
    public ApiResponse<ShiftView> close(@PathVariable UUID id, @Valid @RequestBody CloseShiftRequest request) {
        return ApiResponse.ok(service.closeShift(id, request), "Shift closed");
    }

    @PostMapping("/invoices/{id}/payments")
    @PreAuthorize(COLLECT)
    public ApiResponse<ReceiptView> pay(@PathVariable UUID id, @Valid @RequestBody PaymentRequest request) {
        return ApiResponse.ok(service.pay(id, request), "Payment taken");
    }

    @GetMapping("/payments/{id}/receipt")
    @PreAuthorize(RECEIPTS)
    public ApiResponse<ReceiptView> receipt(@PathVariable UUID id) {
        return ApiResponse.ok(service.receipt(id));
    }
}
