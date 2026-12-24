package health.selam.hms.common.tenant;

import java.util.Set;
import java.util.UUID;

/**
 * Request scoped tenancy. Every repository query filters on the organisation,
 * and on the facility where the data is facility owned.
 */
public final class TenantContext {

    public record Principal(UUID userId, UUID organizationId, UUID facilityId,
                            Set<UUID> allowedFacilities, Set<String> roles, boolean breakGlass) {}

    private static final ThreadLocal<Principal> HOLDER = new ThreadLocal<>();

    private TenantContext() {}

    public static void set(Principal principal) {
        HOLDER.set(principal);
    }

    public static Principal require() {
        Principal p = HOLDER.get();
        if (p == null) {
            throw new IllegalStateException("No tenant context on this thread. The filter did not run.");
        }
        return p;
    }

    public static UUID organizationId() {
        return require().organizationId();
    }

    public static UUID facilityId() {
        return require().facilityId();
    }

    public static boolean canAccessFacility(UUID facilityId) {
        Principal p = require();
        // Break-glass opens one patient's record at the facility being worked at (clinical
        // service, CareAccess); it never opens another facility.
        return p.allowedFacilities().contains(facilityId);
    }

    public static void clear() {
        HOLDER.remove();
    }
}
