package health.selam.hms.billing;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import health.selam.hms.common.facility.FacilityReference;
import health.selam.hms.common.facility.FacilityReferences;
import health.selam.hms.billing.BillingRules.Tariff;
import health.selam.hms.billing.invoices.ChargeConsumer;
import health.selam.hms.billing.invoices.InvoiceDtos.Charge;
import health.selam.hms.billing.invoices.InvoiceService;
import health.selam.hms.billing.tariffs.TariffStore;
import java.time.LocalDate;
import java.math.BigDecimal;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * The billing service over HTTP, with signed tokens shaped as identity issues
 * them, against a real PostgreSQL. Patients are answered by a stub of the
 * patient service. Tariffs and charges arrive by calling what the consumers
 * call; the consumers themselves are tested with a broker in ChargesIT.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(BillingIT.TestBeans.class)
abstract class BillingIT {

    static final String ISSUER = "http://identity.test";
    static final String ADDIS = "Africa/Addis_Ababa";
    static final Instant NOW = Instant.parse("2027-01-04T05:10:00Z");
    static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");
    static final KeyPair KEYS;
    static final PatientServiceStub PATIENTS;
    static final TestClock CLOCK = new TestClock(NOW);

    static {
        postgres.start();
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            KEYS = generator.generateKeyPair();
            PATIENTS = new PatientServiceStub();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.kafka.listener.auto-startup", () -> "false");
        registry.add("spring.kafka.producer.properties.max.block.ms", () -> "50");
        registry.add("selam.patients.service-url", PATIENTS::url);
    }

    @TestConfiguration
    static class TestBeans {
        @Bean
        @Primary
        JwtDecoder testDecoder() {
            NimbusJwtDecoder decoder = NimbusJwtDecoder.withPublicKey((RSAPublicKey) KEYS.getPublic()).build();
            decoder.setJwtValidator(JwtValidators.createDefaultWithIssuer(ISSUER));
            return decoder;
        }

        @Bean
        @Primary
        java.time.Clock testClock() {
            return CLOCK;
        }
    }

    @Autowired TestRestTemplate http;
    @Autowired ObjectMapper json;
    @Autowired FacilityReferences facilities;
    @Autowired JdbcTemplate jdbc;
    @Autowired InvoiceService invoices;
    @Autowired TariffStore tariffs;

    UUID org;
    UUID bole;
    UUID piassa;
    UUID cashierId;
    UUID cashier2Id;
    String cashier;       // takes payments in a shift, issues invoices
    String cashier2;      // a second cashier at the same counter
    String clerk;         // billing clerk: adds charges and issues, takes no money
    String supervisor;    // accountant: reads and closes any shift
    String nurse;         // no billing permission
    String piassaCashier; // a cashier at another branch

    @BeforeEach
    void world() {
        CLOCK.set(NOW);
        org = UUID.randomUUID();
        bole = UUID.randomUUID();
        piassa = UUID.randomUUID();
        Instant seen = Instant.parse("2026-12-01T00:00:00Z");
        facilities.apply(new FacilityReference(bole, org, null, "BOLE", "Selam Bole", "HOSPITAL", "ACTIVE", ADDIS), seen);
        facilities.apply(new FacilityReference(piassa, org, null, "PIASSA", "Selam Piassa", "HOSPITAL", "ACTIVE", ADDIS),
                seen);
        cashierId = UUID.randomUUID();
        cashier2Id = UUID.randomUUID();
        cashier = token(cashierId, "Tigist Alemu", bole, "CASHIER", "patient.read", "billing.invoice", "billing.collect");
        cashier2 = token(cashier2Id, "Dawit Bekele", bole, "CASHIER", "patient.read", "billing.invoice",
                "billing.collect");
        clerk = token(UUID.randomUUID(), "Selam Girma", bole, "BILLING_CLERK", "patient.read", "billing.invoice");
        supervisor = token(UUID.randomUUID(), "Yonas Haile", bole, "ACCOUNTANT", "billing.invoice", "billing.approve",
                "report.read");
        nurse = token(UUID.randomUUID(), "Almaz", bole, "NURSE", "patient.read", "vitals.record");
        piassaCashier = token(UUID.randomUUID(), "Sara", piassa, "CASHIER", "patient.read", "billing.invoice",
                "billing.collect");
    }

    // ---------------------------------------------------------------------------------------------

    /** What the tariff consumer keeps when TariffApproved arrives: an organisation-wide price unless a facility is given. */
    UUID price(String code, String name, UUID facility, String amount, LocalDate from, LocalDate to) {
        UUID id = UUID.randomUUID();
        tariffs.approved(org, UUID.randomUUID(), new Tariff(id, code, name, facility, "CASH", new BigDecimal(amount),
                "ETB", from, to));
        return id;
    }

    UUID price(String code, String name, String amount) {
        return price(code, name, null, amount, LocalDate.of(2026, 1, 1), null);
    }

    /** What the consumer does when a laboratory OrderPlaced arrives. */
    void labOrdered(UUID order, UUID encounter, UUID patient, String code, String name) {
        invoices.capture(new Charge(ChargeConsumer.CLINICAL_ORDER, order, org, bole, patient, encounter, code, name,
                BigDecimal.ONE, LocalDate.of(2027, 1, 4), UUID.randomUUID(), "Abebe Kebede", CLOCK.instant()));
    }

    /** What the consumer does when a pharmacist's MedicationVerified arrives. */
    void verified(UUID source, UUID encounter, UUID patient, String code, String name, String quantity) {
        invoices.capture(new Charge(ChargeConsumer.PRESCRIPTION_ITEM, source, org, bole, patient, encounter, code, name,
                new BigDecimal(quantity), LocalDate.of(2027, 1, 4), null, null, CLOCK.instant()));
    }

    String invoiceOf(UUID encounter) {
        return jdbc.queryForObject("SELECT id::text FROM invoices WHERE encounter_id = ? AND status = 'OPEN'",
                String.class, encounter);
    }

    JsonNode openShift(String token, String counterFloat) {
        return data(post("/api/v1/billing/shifts", token, Map.of("counterName", "Counter 1", "openingFloat",
                counterFloat)));
    }

    static Map<String, Object> cash(String amount, String tendered, String key) {
        return Map.of("method", "CASH", "amount", amount, "tendered", tendered, "idempotencyKey", key);
    }

    static String key() {
        return "pay-" + UUID.randomUUID();
    }

    String token(UUID user, String name, UUID facility, String role, String... permissions) {
        RSAKey jwk = new RSAKey.Builder((RSAPublicKey) KEYS.getPublic()).privateKey(KEYS.getPrivate()).keyID("test")
                .build();
        NimbusJwtEncoder encoder = new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(jwk)));
        Instant now = Instant.now();
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(ISSUER).subject(user.toString()).issuedAt(now).expiresAt(now.plusSeconds(900))
                .claim("sid", UUID.randomUUID().toString())
                .claim("organization_id", org.toString())
                .claim("facility_id", facility.toString())
                .claim("allowed_facilities", List.of(facility.toString()))
                .claim("roles", List.of(role))
                .claim("permissions", List.of(permissions))
                .claim("name", name)
                .build();
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(SignatureAlgorithm.RS256).keyId("test").build(),
                claims)).getTokenValue();
    }

    ResponseEntity<String> get(String path, String token) {
        return exchange(HttpMethod.GET, path, token, null);
    }

    ResponseEntity<String> post(String path, String token, Object body) {
        return exchange(HttpMethod.POST, path, token, body);
    }

    ResponseEntity<String> put(String path, String token, Object body) {
        return exchange(HttpMethod.PUT, path, token, body);
    }

    ResponseEntity<String> exchange(HttpMethod method, String path, String token, Object body) {
        http.getRestTemplate().setRequestFactory(new JdkClientHttpRequestFactory());
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (token != null) {
            headers.setBearerAuth(token);
        }
        return http.exchange(path, method, new HttpEntity<>(body, headers), String.class);
    }

    JsonNode read(ResponseEntity<String> response) {
        try {
            return json.readTree(response.getBody());
        } catch (Exception e) {
            throw new AssertionError("Not JSON (" + response.getStatusCode() + "): " + response.getBody(), e);
        }
    }

    JsonNode data(ResponseEntity<String> response) {
        assertThat(response.getStatusCode().is2xxSuccessful()).as(response.getBody()).isTrue();
        return read(response).get("data");
    }

    String code(ResponseEntity<String> response) {
        return read(response).path("error").path("code").asText(null);
    }
}
