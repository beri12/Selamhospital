package health.selam.hms.gateway;

import java.net.InetSocketAddress;
import java.util.Optional;
import org.springframework.cloud.gateway.filter.ratelimit.KeyResolver;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import reactor.core.publisher.Mono;

/**
 * Rate limits are per user, not per address, once a user is known. A whole
 * hospital often sits behind one address, so limiting signed-in traffic by
 * address would punish a busy branch.
 *
 * Unauthenticated traffic (sign-in, refresh) is keyed by address instead of
 * sharing one bucket, otherwise a single flood would block sign-in for every
 * hospital at once.
 */
@Configuration
public class RateLimitConfig {

    @Bean
    public KeyResolver userKeyResolver() {
        return exchange -> exchange.getPrincipal()
                .map(p -> "user:" + p.getName())
                .switchIfEmpty(Mono.fromSupplier(() -> "anon:" + Optional.ofNullable(exchange.getRequest().getRemoteAddress())
                        .map(InetSocketAddress::getAddress)
                        .map(a -> a.getHostAddress())
                        .orElse("unknown")));
    }
}
