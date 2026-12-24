package health.selam.hms.identity.service;

import health.selam.hms.common.error.DomainException;
import health.selam.hms.common.facility.FacilityReferences;
import health.selam.hms.identity.domain.UserAccount;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * Which assigned facilities a user can work at now, from identity's copy of
 * the organisation service's facilities.
 *
 * Two rules, deliberately different:
 *
 * - **Granting** a facility needs it to be known here and open. An unknown
 *   identifier is refused, so a mistyped or invented facility can no longer be
 *   assigned.
 * - **Working** at an assigned facility is refused only when it is known to be
 *   closed. A facility not yet known here (an assignment made before identity
 *   kept facilities, while the first events are still arriving) stays usable:
 *   withholding it would sign staff out of a working branch because a
 *   message is late, and every service checks its own data before acting.
 *
 * A closed facility stays assigned. If the organisation reopens it, access
 * comes back at the next token refresh without anyone reassigning staff.
 */
@Component
public class FacilityAccess {

    private final FacilityReferences facilities;

    public FacilityAccess(FacilityReferences facilities) {
        this.facilities = facilities;
    }

    /** The user's assigned facilities less those known to be closed, in a stable order. */
    public Set<UUID> workable(UserAccount user) {
        Set<UUID> assigned = user.facilityIds();
        Set<UUID> closed = facilities.closedAmong(user.getOrganizationId(), assigned);
        Set<UUID> open = new LinkedHashSet<>();
        assigned.stream().sorted().filter(f -> !closed.contains(f)).forEach(open::add);
        return Collections.unmodifiableSet(open);
    }

    /** The primary facility if the user can work there, otherwise the first one they can, otherwise none. */
    public Optional<UUID> defaultFacility(UserAccount user, Set<UUID> workable) {
        return user.primaryFacility().filter(workable::contains).or(() -> workable.stream().findFirst());
    }

    /**
     * The facility a user asked to work at: it must be assigned to them and
     * not closed.
     */
    public void requireWorkable(UserAccount user, UUID facilityId, Set<UUID> workable) {
        if (!user.hasFacility(facilityId)) {
            throw new DomainException("FACILITY_NOT_ASSIGNED", "You are not assigned to that facility.",
                    HttpStatus.FORBIDDEN);
        }
        if (!workable.contains(facilityId)) {
            throw new DomainException("FACILITY_INACTIVE",
                    "That facility is closed. Choose another facility you work at.", HttpStatus.CONFLICT);
        }
    }

    /** Every facility in the list must be known here, in this organisation, and open. */
    public void requireGrantable(UUID organizationId, Collection<UUID> facilityIds) {
        for (UUID f : facilityIds) {
            facilities.requireOpen(organizationId, f, "Staff cannot be assigned to it.");
        }
    }
}
