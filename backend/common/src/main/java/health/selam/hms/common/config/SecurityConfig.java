package health.selam.hms.common.config;

import health.selam.hms.common.tenant.TenantFilter;
import jakarta.servlet.DispatcherType;
import java.util.ArrayList;
import java.util.Arrays;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.util.matcher.AntPathRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import java.util.Collection;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Resource server configuration shared by every service. Services never hold a
 * session, the access token carries everything the request needs.
 *
 * Roles in the token's {@code roles} claim become {@code ROLE_*} authorities and
 * permissions in its {@code permissions} claim become {@code PERM_*} authorities,
 * so controllers can say {@code hasRole('DOCTOR')} or
 * {@code hasAuthority('PERM_patient.register')}.
 */
@Configuration
@EnableMethodSecurity
public class SecurityConfig {

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http, TenantFilter tenantFilter,
                                           @Value("${selam.security.public-paths:}") String[] publicPaths,
                                           @Value("${selam.security.mfa-enrolment-paths:}") String[] enrolmentPaths)
            throws Exception {
        List<RequestMatcher> enrolment = Arrays.stream(enrolmentPaths)
                .map(p -> (RequestMatcher) AntPathRequestMatcher.antMatcher(p)).toList();
        http
            .csrf(csrf -> csrf.disable())
            .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(auth -> {
                // A streamed response (server-sent events) finishes on an async
                // dispatch. The request was authorised when it started; the
                // stateless dispatch carries no token to check again.
                auth.dispatcherTypeMatchers(DispatcherType.ASYNC).permitAll();
                auth.requestMatchers("/actuator/health/**", "/actuator/info", "/v3/api-docs/**", "/swagger-ui/**")
                        .permitAll();
                if (publicPaths.length > 0) {
                    auth.requestMatchers(publicPaths).permitAll();
                }
                // A token issued to a user who must set up an authenticator
                // first reaches only the enrolment paths, wherever it is sent.
                auth.anyRequest().access((authentication, context) -> new AuthorizationDecision(
                        isAuthenticated(authentication.get())
                                && (!enrolmentOnly(authentication.get())
                                    || enrolment.stream().anyMatch(m -> m.matches(context.getRequest())))));
            })
            .oauth2ResourceServer(oauth -> oauth.jwt(jwt -> jwt.jwtAuthenticationConverter(selamJwtConverter())))
            // After the bearer token is verified, so the tenant comes from a signed token only.
            .addFilterAfter(tenantFilter, BearerTokenAuthenticationFilter.class);
        return http.build();
    }

    /**
     * The tenant filter is a component so it can be injected above, which would
     * also make Boot register it as a plain servlet filter ahead of security.
     * There it would run with no authentication and, being once per request,
     * skip its real run inside the chain. Registration is switched off here.
     */
    @Bean
    public FilterRegistrationBean<TenantFilter> tenantFilterRegistration(TenantFilter filter) {
        FilterRegistrationBean<TenantFilter> registration = new FilterRegistrationBean<>(filter);
        registration.setEnabled(false);
        return registration;
    }

    private static boolean isAuthenticated(Authentication authentication) {
        return authentication != null && authentication.isAuthenticated()
                && !(authentication instanceof AnonymousAuthenticationToken);
    }

    /** The token says its holder must enrol an authenticator before anything else. */
    public static boolean enrolmentOnly(Authentication authentication) {
        return authentication instanceof JwtAuthenticationToken token
                && Boolean.TRUE.equals(token.getToken().getClaim("mfa_enrolment_only"));
    }

    public static Converter<Jwt, AbstractAuthenticationToken> selamJwtConverter() {
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(SecurityConfig::authorities);
        return converter;
    }

    static Collection<GrantedAuthority> authorities(Jwt jwt) {
        List<GrantedAuthority> result = new ArrayList<>();
        List<String> roles = jwt.getClaimAsStringList("roles");
        if (roles != null) {
            roles.forEach(r -> result.add(new SimpleGrantedAuthority("ROLE_" + r)));
        }
        List<String> permissions = jwt.getClaimAsStringList("permissions");
        if (permissions != null) {
            permissions.forEach(p -> result.add(new SimpleGrantedAuthority("PERM_" + p)));
        }
        return result;
    }
}
