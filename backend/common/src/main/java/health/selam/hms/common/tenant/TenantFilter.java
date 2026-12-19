package health.selam.hms.common.tenant;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Reads organisation, facility and roles from the verified access token and
 * publishes them for the duration of the request. Nothing is taken from a
 * header that a client could set.
 */
@Component
public class TenantFilter extends OncePerRequestFilter {

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        try {
            Authentication auth = SecurityContextHolder.getContext().getAuthentication();
            if (auth != null && auth.getPrincipal() instanceof Jwt jwt) {
                TenantContext.set(fromJwt(jwt));
            }
            chain.doFilter(request, response);
        } finally {
            TenantContext.clear();
        }
    }

    private TenantContext.Principal fromJwt(Jwt jwt) {
        UUID userId = UUID.fromString(jwt.getSubject());
        UUID org = UUID.fromString(jwt.getClaimAsString("organization_id"));
        String facility = jwt.getClaimAsString("facility_id");
        Collection<String> facilities = jwt.getClaimAsStringList("allowed_facilities");
        Set<UUID> allowed = facilities == null ? Set.of()
                : facilities.stream().map(UUID::fromString).collect(Collectors.toCollection(LinkedHashSet::new));
        List<String> roles = jwt.getClaimAsStringList("roles");
        boolean breakGlass = Boolean.TRUE.equals(jwt.getClaim("break_glass"));
        return new TenantContext.Principal(
                userId, org,
                facility == null ? null : UUID.fromString(facility),
                allowed,
                roles == null ? Set.of() : Set.copyOf(roles),
                breakGlass);
    }
}
