package health.selam.hms.pharmacy.stock;

import health.selam.hms.common.api.ApiResponse;
import health.selam.hms.pharmacy.stock.StockDtos.AdjustmentRequest;
import health.selam.hms.pharmacy.stock.StockDtos.ReceiptRequest;
import health.selam.hms.pharmacy.stock.StockDtos.RecallRequest;
import health.selam.hms.pharmacy.stock.StockDtos.StockLine;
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
@RequestMapping("/api/v1/pharmacy")
@Tag(name = "Pharmacy stock", description = "Stock by batch at the facility's pharmacy")
public class StockController {

    private static final String READ = "hasAnyAuthority('PERM_stock.manage', 'PERM_pharmacy.dispense')";
    private static final String MANAGE = "hasAuthority('PERM_stock.manage')";

    private final StockService service;

    public StockController(StockService service) {
        this.service = service;
    }

    @GetMapping("/stock")
    @PreAuthorize(READ)
    public ApiResponse<List<StockLine>> levels(@RequestParam(required = false) UUID medicineId) {
        return ApiResponse.ok(service.levels(medicineId));
    }

    @PostMapping("/stock/receipts")
    @PreAuthorize(MANAGE)
    public ResponseEntity<ApiResponse<StockLine>> receive(@Valid @RequestBody ReceiptRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(service.receive(request), "Stock received"));
    }

    @PostMapping("/stock/{stockId}/adjustments")
    @PreAuthorize(MANAGE)
    public ApiResponse<StockLine> adjust(@PathVariable UUID stockId, @Valid @RequestBody AdjustmentRequest request) {
        return ApiResponse.ok(service.adjust(stockId, request), "Stock corrected");
    }

    @PostMapping("/batches/{batchId}/recall")
    @PreAuthorize(MANAGE)
    public ApiResponse<Void> recall(@PathVariable UUID batchId, @Valid @RequestBody RecallRequest request) {
        service.recall(batchId, request);
        return ApiResponse.ok(null, "Batch recalled");
    }
}
