package health.selam.hms.organization.event;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Events other services use to keep their own reference copies: identity checks
 * facility assignments against facilities, billing caches prices.
 */
public final class OrganizationEvents {

    public static final String FACILITY = "facility";
    public static final String TARIFF = "tariff";

    private OrganizationEvents() {}

    public record FacilityRegistered(UUID facilityId, UUID organizationId, UUID parentId, String code, String name,
                                     String type, String timeZone) {}

    public record FacilityChanged(UUID facilityId, UUID organizationId, String name, String status, String timeZone) {}

    public record TariffApproved(UUID tariffId, UUID organizationId, UUID serviceId, String serviceCode,
                                 UUID facilityId, String payerCategory, BigDecimal amount, String currency,
                                 LocalDate effectiveFrom, LocalDate effectiveTo) {}

    /** An approved tariff was given an end date because a newer one replaces it. */
    public record TariffClosed(UUID tariffId, UUID organizationId, UUID replacedBy, LocalDate effectiveTo) {}
}
