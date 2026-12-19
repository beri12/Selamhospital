package health.selam.hms.clinical;

import health.selam.hms.common.error.AccessDeniedDomainException;
import health.selam.hms.common.error.ConflictException;
import health.selam.hms.common.tenant.TenantContext;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

/** Who is signed in, and the facility they are working at. Clinical work always happens at one facility. */
public final class Workplace {

    public static TenantContext.Principal require() {
        TenantContext.Principal p = TenantContext.require();
        if (p.facilityId() == null) {
            throw new ConflictException("NO_FACILITY_SELECTED", "Choose the facility you are working at first.");
        }
        if (!TenantContext.canAccessFacility(p.facilityId())) {
            throw new AccessDeniedDomainException("You are not assigned to that facility.");
        }
        return p;
    }

    /** The full name the identity service put in the token, kept beside the user id on what they write. */
    public static String signedInName() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth instanceof JwtAuthenticationToken jwt ? jwt.getToken().getClaimAsString("name") : null;
    }

    private Workplace() {}
}
