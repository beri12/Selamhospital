package health.selam.hms.pharmacy;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import health.selam.hms.common.facility.FacilityReference;
import health.selam.hms.common.facility.FacilityReferences;
import health.selam.hms.pharmacy.dispensing.DispensingDtos.IncomingPrescription;
import health.selam.hms.pharmacy.dispensing.DispensingService;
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
 * The pharmacy service over HTTP, with signed tokens shaped as identity issues
 * them, against a real PostgreSQL. Patients are answered by a stub of the
 * patient service. Prescriptions arrive by calling the service the consumer
 * calls; the consumer itself is tested with a broker in PrescriptionsIT.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(PharmacyIT.TestBeans.class)
abstract class PharmacyIT {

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
    @Autowired DispensingService dispensing;

    UUID org;
    UUID bole;
    UUID piassa;
    UUID doctorId;
    UUID pharmId;
    UUID pharm2Id;
    String pharm;        // verifies and dispenses, keeps the formulary
    String pharm2;       // a second pharmacist, for controlled medicines
    String store;        // the inventory officer: receives and corrects stock
    String doctor;       // prescribes and reads what was given
    String piassaPharm;  // a pharmacist at another branch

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
        pharmId = UUID.randomUUID();
        pharm2Id = UUID.randomUUID();
        pharm = token(pharmId, "Hirut Tesfaye", bole, "PHARMACIST", "patient.read", "pharmacy.dispense", "stock.manage",
                "formulary.manage");
        pharm2 = token(pharm2Id, "Meron Assefa", bole, "PHARMACIST", "patient.read", "pharmacy.dispense",
                "stock.manage", "formulary.manage");
        store = token(UUID.randomUUID(), "Kebede Tadesse", bole, "INVENTORY_OFFICER", "stock.manage");
        doctor = token(doctorId, "Abebe Kebede", bole, "DOCTOR", "order.place", "prescription.write",
                "encounter.document");
        piassaPharm = token(UUID.randomUUID(), "Sara", piassa, "PHARMACIST", "patient.read", "pharmacy.dispense",
                "stock.manage");
    }

    // ---------------------------------------------------------------------------------------------

    static Map<String, Object> medicine(String code, String generic, String strength, String form, String unit,
                                        String drugClass, boolean controlled) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("code", code);
        m.put("genericName", generic);
        m.put("strength", strength);
        m.put("dosageForm", form);
        m.put("unitOfIssue", unit);
        m.put("drugClass", drugClass);
        m.put("controlled", controlled);
        m.put("active", true);
        return m;
    }

    JsonNode amoxicillin() {
        return data(post("/api/v1/pharmacy/medicines", pharm,
                medicine("AMOX500", "Amoxicillin", "500 mg", "CAPSULE", "CAPSULE", "PENICILLIN", false)));
    }

    JsonNode morphine() {
        return data(post("/api/v1/pharmacy/medicines", pharm,
                medicine("MORPH10", "Morphine sulfate", "10 mg", "TABLET", "TABLET", "OPIOID", true)));
    }

    JsonNode receive(String medicineId, String batch, String expiry, String quantity) {
        return data(post("/api/v1/pharmacy/stock/receipts", store,
                Map.of("medicineId", medicineId, "batchNumber", batch, "expiryDate", expiry, "quantity", quantity)));
    }

    /** What the consumer does when the clinical service's OrderPlaced arrives. Returns the prescription. */
    UUID prescribe(UUID encounter, UUID patient, String code, String quantity, String priority) {
        return prescribe(UUID.randomUUID(), encounter, patient, code, quantity, priority);
    }

    UUID prescribe(UUID order, UUID encounter, UUID patient, String code, String quantity, String priority) {
        dispensing.receive(new IncomingPrescription(order, encounter, org, bole, patient, code, null, "500 mg",
                "ORAL", "Three times a day", 7, new BigDecimal(quantity), "After food", priority, null, doctorId,
                "Abebe Kebede", CLOCK.instant()));
        return jdbc.queryForObject("SELECT prescription_id FROM prescription_items WHERE clinical_order_id = ?",
                UUID.class, order);
    }

    /** What the consumer does when billing's ChargesCleared names this item as paid. */
    void paid(String item) {
        dispensing.paymentCleared(org, List.of(UUID.fromString(item)), "PAID", "BOLE-INV-2027-000001",
                "Tigist Alemu", Instant.parse("2027-01-04T06:00:00Z"), null);
    }

    String itemId(JsonNode prescription, String code) {
        for (JsonNode i : prescription.get("items")) {
            if (i.get("medicineCode").asText().equals(code)) {
                return i.get("id").asText();
            }
        }
        throw new AssertionError("No item " + code + " in " + prescription);
    }

    static Map<String, Object> dispense(String itemId, String quantity) {
        return Map.of("lines", List.of(Map.of("itemId", itemId, "quantity", quantity)), "counselled", true);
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
