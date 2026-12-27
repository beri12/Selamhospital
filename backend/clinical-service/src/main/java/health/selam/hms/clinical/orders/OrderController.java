package health.selam.hms.clinical.orders;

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
@RequestMapping("/api/v1/encounters/{encounterId}/orders")
@Tag(name = "Orders", description = "Orders placed from a consultation")
public class OrderController {

    private final OrderService service;

    public OrderController(OrderService service) {
        this.service = service;
    }

    @PostMapping
    @PreAuthorize("hasAuthority('PERM_order.place')")
    @Operation(summary = "Place a laboratory, imaging, medication or procedure order")
    public ResponseEntity<ApiResponse<OrderDtos.OrderResponse>> place(
            @PathVariable UUID encounterId, @Valid @RequestBody OrderDtos.PlaceOrderRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok(service.place(encounterId, request), "Order placed"));
    }

    @PostMapping("/laboratory")
    @PreAuthorize("hasAuthority('PERM_order.place')")
    @Operation(summary = "Place several laboratory orders together, all or none")
    public ResponseEntity<ApiResponse<List<OrderDtos.OrderResponse>>> placeLaboratory(
            @PathVariable UUID encounterId, @Valid @RequestBody OrderDtos.LabOrdersRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok(service.placeLaboratory(encounterId, request), "Orders placed"));
    }

    @GetMapping
    @PreAuthorize("hasAnyAuthority('PERM_order.place', 'PERM_encounter.document', 'PERM_encounter.sign')")
    public ApiResponse<List<OrderDtos.OrderResponse>> list(@PathVariable UUID encounterId) {
        return ApiResponse.ok(service.of(encounterId));
    }
}
