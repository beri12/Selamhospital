package health.selam.hms.gateway;

import org.springframework.cloud.gateway.filter.ratelimit.KeyResolver;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import reactor.core.publisher.Mono;

/**
 * Rate limits are per user, not per address. A whole hospital often sits behind
 * one address, so limiting by address would punish a busy branch.
 */
@Configuration
public class RateLimitConfig {

    @Bean
    public KeyResolver userKeyResolver() {
        return exchange -> exchange.getPrincipal()
                .map(p -> p.getName())
                .defaultIfEmpty("anonymous")
                .flatMap(Mono::just);
    }
}
