package health.selam.hms.organization.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * The price of one service for one payer category, from a date, either for the
 * whole organisation or for one facility.
 *
 * A tariff is drafted by one person and approved or rejected by another. Only an
 * approved tariff prices anything, and an approved tariff's amount never changes:
 * a new price is a new tariff, which closes the previous one the day before it
 * starts. Invoices already raised keep the price they were raised at.
 */
@Entity
@Table(name = "tariffs")
public class Tariff {

    @Id
    private UUID id;

    @Column(name = "organization_id", nullable = false, updatable = false)
    private UUID organizationId;

    @Column(name = "service_id", nullable = false, updatable = false)
    private UUID serviceId;

    @Column(name = "facility_id", updatable = false)
    private UUID facilityId;

    @Enumerated(EnumType.STRING)
    @Column(name = "payer_category", nullable = false, length = 20, updatable = false)
    private PayerCategory payerCategory;

    @Column(name = "amount", nullable = false, precision = 19, scale = 4, updatable = false)
    private BigDecimal amount;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "currency", nullable = false, length = 3, columnDefinition = "char(3)", updatable = false)
    private String currency;

    @Column(name = "effective_from", nullable = false, updatable = false)
    private LocalDate effectiveFrom;

    @Column(name = "effective_to")
    private LocalDate effectiveTo;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private TariffStatus status;

    @Column(name = "reason", nullable = false, length = 400, updatable = false)
    private String reason;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "created_by", nullable = false, updatable = false)
    private UUID createdBy;

    @Column(name = "decided_at")
    private Instant decidedAt;

    @Column(name = "decided_by")
    private UUID decidedBy;

    @Column(name = "decision_note", length = 400)
    private String decisionNote;

    @Version
    private long version;

    protected Tariff() {}

    public static Tariff draft(UUID id, UUID organizationId, UUID serviceId, UUID facilityId,
                               PayerCategory payerCategory, BigDecimal amount, String currency,
                               LocalDate effectiveFrom, LocalDate effectiveTo, String reason,
                               UUID createdBy, Instant now) {
        if (amount.signum() < 0) {
            throw new TariffRuleException("NEGATIVE_AMOUNT", "A price cannot be negative.");
        }
        if (amount.stripTrailingZeros().scale() > 2) {
            throw new TariffRuleException("AMOUNT_PRECISION", "A price has at most two decimal places.");
        }
        if (effectiveTo != null && effectiveTo.isBefore(effectiveFrom)) {
            throw new TariffRuleException("INVALID_DATES", "The end date is before the start date.");
        }
        Tariff t = new Tariff();
        t.id = id;
        t.organizationId = organizationId;
        t.serviceId = serviceId;
        t.facilityId = facilityId;
        t.payerCategory = payerCategory;
        t.amount = amount;
        t.currency = currency;
        t.effectiveFrom = effectiveFrom;
        t.effectiveTo = effectiveTo;
        t.status = TariffStatus.DRAFT;
        t.reason = reason;
        t.createdAt = now;
        t.createdBy = createdBy;
        return t;
    }

    /**
     * Approves this draft. The caller has locked the service row and passes the
     * tariffs already approved for the same service, payer category and facility.
     * The one this replaces is closed the day before this one starts; one that
     * starts on or after this one is a conflict a person must resolve.
     *
     * @return the approved tariffs that were given an end date
     */
    public List<Tariff> approve(UUID approver, LocalDate today, Iterable<Tariff> approvedForSameKey, Instant now) {
        requireDecidable(approver);
        List<Tariff> closed = new ArrayList<>();
        if (effectiveFrom.isBefore(today)) {
            throw new TariffRuleException("BACKDATED_TARIFF",
                    "A tariff cannot take effect before the day it is approved. Draft a new one from today or later.");
        }
        for (Tariff other : approvedForSameKey) {
            if (!other.sameKeyAs(this) || other.status != TariffStatus.APPROVED) {
                throw new IllegalArgumentException("Tariff " + other.id + " is not an approved tariff for this key");
            }
            if (!other.effectiveFrom.isBefore(effectiveFrom)) {
                throw new TariffRuleException("TARIFF_OVERLAP",
                        "An approved tariff already starts on " + other.effectiveFrom
                                + ". Approve tariffs in date order.");
            }
            if (other.effectiveTo == null || !other.effectiveTo.isBefore(effectiveFrom)) {
                other.effectiveTo = effectiveFrom.minusDays(1);
                closed.add(other);
            }
        }
        this.status = TariffStatus.APPROVED;
        this.decidedBy = approver;
        this.decidedAt = now;
        return closed;
    }

    public void reject(UUID approver, String note, Instant now) {
        requireDecidable(approver);
        if (note == null || note.isBlank()) {
            throw new TariffRuleException("REASON_REQUIRED", "Say why the tariff is rejected.");
        }
        this.status = TariffStatus.REJECTED;
        this.decidedBy = approver;
        this.decidedAt = now;
        this.decisionNote = note;
    }

    public boolean appliesOn(LocalDate date) {
        return status == TariffStatus.APPROVED && !effectiveFrom.isAfter(date)
                && (effectiveTo == null || !effectiveTo.isBefore(date));
    }

    public boolean sameKeyAs(Tariff other) {
        return serviceId.equals(other.serviceId) && payerCategory == other.payerCategory
                && Objects.equals(facilityId, other.facilityId);
    }

    private void requireDecidable(UUID approver) {
        if (status != TariffStatus.DRAFT) {
            throw new TariffRuleException("TARIFF_ALREADY_DECIDED", "This tariff was already " + status.name().toLowerCase() + ".");
        }
        if (createdBy.equals(approver)) {
            throw new TariffRuleException("SAME_PERSON",
                    "The person who drafted a tariff cannot approve or reject it.");
        }
    }

    public UUID getId() { return id; }
    public UUID getOrganizationId() { return organizationId; }
    public UUID getServiceId() { return serviceId; }
    public UUID getFacilityId() { return facilityId; }
    public PayerCategory getPayerCategory() { return payerCategory; }
    public BigDecimal getAmount() { return amount; }
    public String getCurrency() { return currency; }
    public LocalDate getEffectiveFrom() { return effectiveFrom; }
    public LocalDate getEffectiveTo() { return effectiveTo; }
    public TariffStatus getStatus() { return status; }
    public String getReason() { return reason; }
    public Instant getCreatedAt() { return createdAt; }
    public UUID getCreatedBy() { return createdBy; }
    public Instant getDecidedAt() { return decidedAt; }
    public UUID getDecidedBy() { return decidedBy; }
    public String getDecisionNote() { return decisionNote; }
}
