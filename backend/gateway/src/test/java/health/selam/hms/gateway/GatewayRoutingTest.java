package health.selam.hms.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import org.junit.jupiter.api.Test;

/**
 * Pins the routing table. A route whose predicates can never match is silent
 * in production: the request simply gets a 404 at the edge.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://localhost:1/jwks")
class GatewayRoutingTest {

    @Autowired
    private RouteLocator routes;

    @Autowired
    private WebTestClient client;

    @ParameterizedTest(name = "{0} goes to {1}")
    @CsvSource({
            "/api/v1/auth/login, identity",
            "/api/v1/users/123, identity",
            "/api/v1/roles, identity",
            "/api/v1/permissions, identity",
            "/.well-known/jwks.json, identity",
            "/api/v1/organization, organization",
            "/api/v1/facilities, organization",
            "/api/v1/facilities/1/departments, organization",
            "/api/v1/departments/1/locations, organization",
            "/api/v1/locations/1/deactivate, organization",
            "/api/v1/catalogue/price, organization",
            "/api/v1/audit/events, audit",
            "/api/v1/patients/search, patient",
            "/api/v1/appointments, appointment",
            "/api/v1/appointments/1/check-in, appointment",
            "/api/v1/doctors, appointment",
            "/api/v1/doctors/1/day, appointment",
            "/api/v1/schedules/1/end, appointment",
            "/api/v1/clinics, appointment",
            "/api/v1/clinics/1/queue/stream, appointment",
            "/api/v1/tickets/1/call, appointment",
            "/api/v1/encounters/1/orders, clinical",
            "/api/v1/triage, clinical",
            "/api/v1/triage/1, clinical",
            "/api/v1/care-access/patients/1/break-glass, clinical",
            "/api/v1/nursing/patients/1/administrations, clinical",
            "/api/v1/lab/orders, laboratory",
            "/api/v1/pharmacy/dispense, pharmacy",
            "/api/v1/billing/invoices, billing",
            "/api/v1/beds, admission",
            "/api/v1/wards/1/beds, admission",
            "/api/v1/admissions/1/discharge, admission",
            "/mobile/v1/home, mobile-bff"
    })
    @DisplayName("Every service path reaches its service")
    void routes(String path, String expectedRoute) {
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get(path));
        List<String> matched = Flux.from(routes.getRoutes())
                .filterWhen(r -> Mono.from(r.getPredicate().apply(exchange)))
                .map(Route::getId)
                .collectList()
                .block();
        assertThat(matched).containsExactly(expectedRoute);
    }

    @Test
    @DisplayName("Sign-in passes the edge without a token; everything else needs one")
    void edgeSecurity() {
        // The identity service is not running, so a permitted request fails downstream (5xx), not with 401.
        client.post().uri("/api/v1/auth/login").exchange()
                .expectStatus().value(s -> assertThat(s).isNotEqualTo(401).isNotEqualTo(403));
        client.get().uri("/api/v1/patients/search?term=ab").exchange().expectStatus().isUnauthorized();
        client.get().uri("/api/v1/users").exchange().expectStatus().isUnauthorized();
    }
}
