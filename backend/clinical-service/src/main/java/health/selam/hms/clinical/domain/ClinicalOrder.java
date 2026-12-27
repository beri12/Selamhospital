package health.selam.hms.clinical.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * One order placed during an encounter. The clinical service owns the intent.
 * The laboratory, radiology and pharmacy services own the fulfilment, and they
 * learn about the order from the event, not from a shared table.
 */
@Entity
@Table(name = "clinical_orders")
public class ClinicalOrder {

    @Id
    private UUID id;

    @Column(name = "encounter_id", nullable = false)
    private UUID encounterId;

    @Column(name = "patient_id", nullable = false)
    private UUID patientId;

    @Column(name = "organization_id", nullable = false)
    private UUID organizationId;

    @Column(name = "facility_id", nullable = false)
    private UUID facilityId;

    @Enumerated(EnumType.STRING)
    @Column(name = "order_type", nullable = false, length = 30)
    private OrderType orderType;

    @Column(name = "item_code", nullable = false, length = 60)
    private String itemCode;

    @Column(name = "item_name", nullable = false, length = 255)
    private String itemName;

    @Column(name = "instructions", length = 500)
    private String instructions;

    @Enumerated(EnumType.STRING)
    @Column(name = "priority", nullable = false, length = 20)
    private OrderPriority priority;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 30)
    private OrderStatus status;

    @Column(name = "ordered_by", nullable = false)
    private UUID orderedBy;

    @Column(name = "ordered_by_name", length = 160)
    private String orderedByName;

    @Column(name = "ordered_at", nullable = false)
    private Instant orderedAt;

    @Column(name = "override_reason", length = 500)
    private String overrideReason;

    @Column(name = "dose", length = 120)
    private String dose;

    @Column(name = "route", length = 40)
    private String route;

    @Column(name = "frequency", length = 120)
    private String frequency;

    @Column(name = "duration_days")
    private Integer durationDays;

    @Column(name = "quantity", precision = 14, scale = 3)
    private BigDecimal quantity;

    @Column(name = "clinical_indication", length = 500)
    private String clinicalIndication;

    /** Not stored: the formulary's unit, for the response. */
    @jakarta.persistence.Transient
    private String unitOfIssue;

    protected ClinicalOrder() {}

    public static ClinicalOrder place(UUID id, UUID encounterId, UUID patientId, UUID organizationId,
                                      UUID facilityId, OrderType type, String code, String name,
                                      String instructions, OrderPriority priority, UUID orderedBy,
                                      String orderedByName, Instant orderedAt) {
        ClinicalOrder o = new ClinicalOrder();
        o.id = id;
        o.encounterId = encounterId;
        o.patientId = patientId;
        o.organizationId = organizationId;
        o.facilityId = facilityId;
        o.orderType = type;
        o.itemCode = code;
        o.itemName = name;
        o.instructions = instructions;
        o.priority = priority;
        o.status = OrderStatus.PLACED;
        o.orderedBy = orderedBy;
        o.orderedByName = orderedByName;
        o.orderedAt = orderedAt;
        return o;
    }

    /** What a medication order asks the pharmacy to give. */
    public void prescribe(String dose, String route, String frequency, Integer durationDays, BigDecimal quantity,
                          String unitOfIssue) {
        this.dose = dose;
        this.route = route;
        this.frequency = frequency;
        this.durationDays = durationDays;
        this.quantity = quantity;
        this.unitOfIssue = unitOfIssue;
    }

    /** Why it is asked for, for whoever carries it out. */
    public void indicatedBy(String indication) {
        this.clinicalIndication = indication;
    }

    public String getClinicalIndication() {
        return clinicalIndication;
    }

    public void recordSafetyOverride(String reason) {
        this.overrideReason = reason;
    }

    public void cancel() {
        if (status != OrderStatus.PLACED) {
            throw new IllegalStateException("Only an order that has not been acted on can be cancelled.");
        }
        this.status = OrderStatus.CANCELLED;
    }

    public UUID getId() { return id; }
    public UUID getEncounterId() { return encounterId; }
    public UUID getPatientId() { return patientId; }
    public UUID getFacilityId() { return facilityId; }
    public OrderType getOrderType() { return orderType; }
    public String getItemCode() { return itemCode; }
    public String getItemName() { return itemName; }
    public String getInstructions() { return instructions; }
    public OrderPriority getPriority() { return priority; }
    public OrderStatus getStatus() { return status; }
    public UUID getOrderedBy() { return orderedBy; }
    public String getOrderedByName() { return orderedByName; }
    public Instant getOrderedAt() { return orderedAt; }
    public String getOverrideReason() { return overrideReason; }
    public String getDose() { return dose; }
    public String getRoute() { return route; }
    public String getFrequency() { return frequency; }
    public Integer getDurationDays() { return durationDays; }
    public BigDecimal getQuantity() { return quantity; }
    public String getUnitOfIssue() { return unitOfIssue; }
}
