package health.selam.hms.admission;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import health.selam.hms.common.facility.FacilityReference;
import health.selam.hms.common.facility.FacilityReferences;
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
 * The admission service over HTTP, with signed tokens shaped as identity
 * issues them, against a real PostgreSQL. Patients are answered by a stub of
 * the patient service.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(AdmissionIT.TestBeans.class)
abstract class AdmissionIT {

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

    UUID org;
    UUID bole;
    UUID piassa;
    UUID doctorId;
    String admin;        // sets up wards and beds
    String doctor;       // asks for admission, signs the discharge summary
    String nurse;        // admits, moves and discharges; keeps beds
    String cashier;      // clears the bill as paid
    String supervisor;   // may defer the bill
    String piassaNurse;  // a nurse at another branch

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
        doctorId = UUID.randomUUID();
        admin = token(UUID.randomUUID(), "Selam Admin", bole, "HOSPITAL_ADMIN", "ward.manage", "admission.manage");
        doctor = token(doctorId, "Abebe Kebede", bole, "DOCTOR", "patient.read", "admission.request",
                "encounter.document", "encounter.sign");
        nurse = token(UUID.randomUUID(), "Hanna Girma", bole, "NURSE", "patient.read", "admission.manage");
        cashier = token(UUID.randomUUID(), "Tigist Alemu", bole, "CASHIER", "billing.collect");
        supervisor = token(UUID.randomUUID(), "Dawit Haile", bole, "ACCOUNTANT", "billing.approve");
        piassaNurse = token(UUID.randomUUID(), "Sara Bekele", piassa, "NURSE", "patient.read", "admission.manage");
    }

    // ---------------------------------------------------------------------------------------------

    /** A ward with the given beds; returns the ward as the board shows it. */
    JsonNode ward(String name, String type, String... beds) {
        JsonNode w = data(post("/api/v1/wards", admin, Map.of("name", name, "wardType", type)));
        for (String b : beds) {
            w = data(post("/api/v1/wards/" + w.get("id").asText() + "/beds", admin, Map.of("label", b)));
        }
        return w;
    }

    String bedId(JsonNode ward, String label) {
        for (JsonNode b : ward.get("beds")) {
            if (b.get("label").asText().equals(label)) {
                return b.get("id").asText();
            }
        }
        throw new AssertionError("No bed " + label + " in " + ward);
    }

    JsonNode bed(String bedId) {
        for (JsonNode w : data(get("/api/v1/wards", nurse))) {
            for (JsonNode b : w.get("beds")) {
                if (b.get("id").asText().equals(bedId)) {
                    return b;
                }
            }
        }
        throw new AssertionError("No bed " + bedId + " on the board");
    }

    String request(UUID patient, String urgency) {
        return data(post("/api/v1/admissions/requests", doctor, Map.of("patientId", patient.toString(),
                "wardType", "MEDICAL", "urgency", urgency, "reason", "Community-acquired pneumonia, needs IV antibiotics")))
                .get("id").asText();
    }

    ResponseEntity<String> admit(String token, String request, String bed) {
        return post("/api/v1/admissions", token, Map.of("requestId", request, "bedId", bed, "admissionType", "EMERGENCY"));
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
