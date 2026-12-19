package health.selam.hms.organization.service;

import health.selam.hms.common.error.AccessDeniedDomainException;
import health.selam.hms.common.tenant.TenantContext;
import health.selam.hms.organization.domain.Facility;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * The facility half of authorisation. The permission half (facility.manage,
 * tariff.manage, billing.approve) is checked on the controller.
 *
 * Organisation and platform administrators act on every facility in their
 * organisation. Anyone else acts on the facilities they are assigned to and,
 * for a hospital they are assigned to, the branches under it.
 */
@Component
public class OrganizationAccess {

    private static final java.util.Set<String> ORGANIZATION_WIDE = java.util.Set.of("ORG_ADMIN", "SUPER_ADMIN");

    public UUID organizationId() {
        return TenantContext.organizationId();
    }

    public UUID actor() {
        return TenantContext.require().userId();
    }

    public boolean isOrganizationWide() {
        return TenantContext.require().roles().stream().anyMatch(ORGANIZATION_WIDE::contains);
    }

    public void requireOrganizationWide(String what) {
        if (!isOrganizationWide()) {
            throw new AccessDeniedDomainException("Only an organisation administrator can " + what + ".");
        }
    }

    public boolean canManage(Facility facility) {
        if (isOrganizationWide()) {
            return true;
        }
        var allowed = TenantContext.require().allowedFacilities();
        return allowed.contains(facility.getId())
                || (facility.getParentId() != null && allowed.contains(facility.getParentId()));
    }

    public void requireManage(Facility facility) {
        if (!canManage(facility)) {
            throw new AccessDeniedDomainException("You are not assigned to " + facility.getName() + ".");
        }
    }
}
