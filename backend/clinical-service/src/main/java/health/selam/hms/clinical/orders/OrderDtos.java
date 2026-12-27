package health.selam.hms.clinical.orders;

import health.selam.hms.clinical.domain.ClinicalOrder;
import health.selam.hms.clinical.domain.OrderPriority;
import health.selam.hms.clinical.domain.OrderType;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Placing and listing clinical orders. */
public final class OrderDtos {

    /**
     * For a medication order, {@code itemCode} is the formulary code, and dose,
     * frequency and quantity (in the medicine's unit of issue) are required.
     */
    public record PlaceOrderRequest(
            @NotNull OrderType orderType,
            @NotBlank @Size(max = 60) String itemCode,
            @NotBlank @Size(max = 255) String itemName,
            @Size(max = 500) String instructions,
            @NotNull OrderPriority priority,
            @Size(max = 500) String safetyOverrideReason,
            @Size(max = 120) String dose,
            @Size(max = 40) String route,
            @Size(max = 120) String frequency,
            @Min(1) @Max(3650) Integer durationDays,
            @DecimalMin("0.001") @DecimalMax("9999999") @Digits(integer = 7, fraction = 3) BigDecimal quantity) {

        public PlaceOrderRequest(OrderType orderType, String itemCode, String itemName, String instructions,
                                 OrderPriority priority, String safetyOverrideReason) {
            this(orderType, itemCode, itemName, instructions, priority, safetyOverrideReason, null, null, null, null,
                    null);
        }
    }

    /** Several laboratory tests asked for together: all are placed, or none. */
    public record LabOrdersRequest(
            @NotEmpty @Size(max = 30) List<@NotBlank @Size(max = 60) String> testCodes,
            @NotNull OrderPriority priority,
            @Size(max = 500) String clinicalIndication,
            @Size(max = 500) String instructions) {}

    public record OrderResponse(UUID id, OrderType orderType, String itemCode, String itemName,
                                OrderPriority priority, String status, Instant orderedAt, String warning,
                                String dose, String route, String frequency, Integer durationDays,
                                BigDecimal quantity, String unitOfIssue, String safetyOverrideReason) {

        public static OrderResponse from(ClinicalOrder o, String warning) {
            return new OrderResponse(o.getId(), o.getOrderType(), o.getItemCode(), o.getItemName(),
                    o.getPriority(), o.getStatus().name(), o.getOrderedAt(), warning, o.getDose(), o.getRoute(),
                    o.getFrequency(), o.getDurationDays(), o.getQuantity(), o.getUnitOfIssue(),
                    o.getOverrideReason());
        }
    }

    private OrderDtos() {}
}
