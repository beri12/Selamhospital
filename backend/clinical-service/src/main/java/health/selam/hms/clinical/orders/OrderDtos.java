package health.selam.hms.clinical.orders;

import health.selam.hms.clinical.domain.ClinicalOrder;
import health.selam.hms.clinical.domain.OrderPriority;
import health.selam.hms.clinical.domain.OrderType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.UUID;

/** Placing and listing clinical orders. */
public final class OrderDtos {

    public record PlaceOrderRequest(
            @NotNull OrderType orderType,
            @NotBlank @Size(max = 60) String itemCode,
            @NotBlank @Size(max = 255) String itemName,
            @Size(max = 500) String instructions,
            @NotNull OrderPriority priority,
            @Size(max = 500) String safetyOverrideReason) {}

    public record OrderResponse(UUID id, OrderType orderType, String itemCode, String itemName,
                                OrderPriority priority, String status, Instant orderedAt, String warning) {

        public static OrderResponse from(ClinicalOrder o, String warning) {
            return new OrderResponse(o.getId(), o.getOrderType(), o.getItemCode(), o.getItemName(),
                    o.getPriority(), o.getStatus().name(), o.getOrderedAt(), warning);
        }
    }

    private OrderDtos() {}
}
