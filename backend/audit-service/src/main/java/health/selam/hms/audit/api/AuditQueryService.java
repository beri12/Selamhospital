package health.selam.hms.audit.api;

import health.selam.hms.audit.store.AuditRecord;
import health.selam.hms.audit.store.AuditStore;
import health.selam.hms.common.api.PageResponse;
import health.selam.hms.common.audit.Audited;
import health.selam.hms.common.error.DomainException;
import health.selam.hms.common.tenant.TenantContext;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * Searches the trail for one organisation.
 *
 * Organisation and platform administrators see the whole organisation. Anyone
 * else holding audit.read, such as an auditor assigned to one hospital, sees
 * rows for the facilities they are assigned to, and not rows that belong to no
 * facility. Reading the trail is itself recorded.
 */
@Service
public class AuditQueryService {

    static final Set<String> ORGANIZATION_WIDE = Set.of("ORG_ADMIN", "SUPER_ADMIN");
    static final Duration DEFAULT_RANGE = Duration.ofDays(30);
    static final Duration LONGEST_RANGE = Duration.ofDays(366);
    static final int LARGEST_PAGE = 200;

    private final AuditStore store;
    private final Clock clock;

    public AuditQueryService(AuditStore store, Clock clock) {
        this.store = store;
        this.clock = clock;
    }

    @Audited(action = "AUDIT_SEARCH", resourceType = "audit_trail")
    public PageResponse<AuditView> search(AuditSearch search) {
        TenantContext.Principal p = TenantContext.require();
        Instant to = search.to() == null ? clock.instant() : search.to();
        Instant from = search.from() == null ? to.minus(DEFAULT_RANGE) : search.from();
        if (!from.isBefore(to)) {
            throw invalid("RANGE_INVALID", "The start of the range must be before its end.");
        }
        if (Duration.between(from, to).compareTo(LONGEST_RANGE) > 0) {
            throw invalid("RANGE_TOO_LONG", "Search at most 366 days at a time.");
        }
        int page = search.page() == null ? 0 : search.page();
        int size = search.size() == null ? 50 : search.size();
        if (page < 0 || size < 1 || size > LARGEST_PAGE) {
            throw invalid("PAGE_INVALID", "Pages start at 0 and hold 1 to " + LARGEST_PAGE + " rows.");
        }
        boolean wide = p.roles().stream().anyMatch(ORGANIZATION_WIDE::contains);
        AuditStore.Query q = new AuditStore.Query(p.organizationId(), wide ? null : p.allowedFacilities(),
                search.facilityId(), search.userId(), search.resourceType(), search.resourceId(),
                search.action(), search.outcome(), search.breakGlass(), from, to);
        long total = store.count(q);
        List<AuditView> items = store.search(q, page, size).stream().map(AuditView::of).toList();
        return new PageResponse<>(items, page, size, total, (int) ((total + size - 1) / size));
    }

    private static DomainException invalid(String code, String message) {
        return new DomainException(code, message, HttpStatus.BAD_REQUEST);
    }

    public record AuditView(java.util.UUID id, java.util.UUID userId, java.util.UUID facilityId, String action,
                            String resourceType, String resourceId, String outcome, String purpose,
                            boolean breakGlass, String sourceApplication, String correlationId,
                            Instant occurredAt, Instant receivedAt) {

        static AuditView of(AuditRecord r) {
            return new AuditView(r.id(), r.userId(), r.facilityId(), r.action(), r.resourceType(), r.resourceId(),
                    r.outcome(), r.purpose(), r.breakGlass(), r.sourceApplication(), r.correlationId(),
                    r.occurredAt(), r.receivedAt());
        }
    }

    public record AuditSearch(java.util.UUID facilityId, java.util.UUID userId, String resourceType,
                              String resourceId, String action, String outcome, Boolean breakGlass,
                              Instant from, Instant to, Integer page, Integer size) {}
}
