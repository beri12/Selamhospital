package health.selam.hms.laboratory;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import health.selam.hms.common.facility.FacilityReference;
import health.selam.hms.common.facility.FacilityReferences;
import health.selam.hms.laboratory.orders.LabDtos.IncomingOrder;
import health.selam.hms.laboratory.orders.LabService;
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
 * The laboratory service over HTTP, with signed tokens shaped as identity
 * issues them, against a real PostgreSQL. Patients are answered by a stub of
 * the patient service. Orders arrive by calling the service the consumer
 * calls; the consumer itself is tested with a broker in ClinicalOrdersIT.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(LabIT.TestBeans.class)
abstract class LabIT {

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
    @Autowired LabService lab;

    UUID org;
    UUID bole;
    UUID piassa;
    UUID doctorId;
    UUID techId;
    UUID pathId;
    String nurse;       // collects specimens on the ward
    String tech;        // receives specimens and enters results
    String path;        // verifies, and keeps the catalogue
    String path2;       // a second pathologist
    String doctor;      // orders, reads and reviews
    String piassaTech;  // a technician at another branch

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
        techId = UUID.randomUUID();
        pathId = UUID.randomUUID();
        nurse = token(UUID.randomUUID(), "Tigist Alemu", bole, "NURSE", "lab.collect", "encounter.document");
        tech = token(techId, "Dawit Girma", bole, "LAB_TECHNICIAN", "patient.read", "lab.collect", "lab.process");
        path = token(pathId, "Lemlem Haile", bole, "PATHOLOGIST", "patient.read", "lab.collect", "lab.process",
                "lab.verify", "lab.catalogue.manage");
        path2 = token(UUID.randomUUID(), "Yonas Bekele", bole, "PATHOLOGIST", "patient.read", "lab.collect",
                "lab.process", "lab.verify", "lab.catalogue.manage");
        doctor = token(doctorId, "Abebe Kebede", bole, "DOCTOR", "order.place", "encounter.document", "encounter.sign");
        piassaTech = token(UUID.randomUUID(), "Sara", piassa, "LAB_TECHNICIAN", "lab.collect", "lab.process");
    }

    // ---------------------------------------------------------------------------------------------

    /** A full blood count, cut down: haemoglobin with adult ranges by sex, and a written blood film. */
    Map<String, Object> haemoglobinTest(String code) {
        Map<String, Object> female = range("FEMALE", 18, null, "12", "16", "7", "20");
        Map<String, Object> male = range("MALE", 18, null, "13.5", "17.5", "7", "20");
        Map<String, Object> hgb = analyte("HGB", "Haemoglobin", "NUMERIC", "g/dL", 1, List.of(female, male));
        Map<String, Object> film = analyte("FILM", "Blood film", "TEXT", null, null, List.of());
        return test(code, "Haemoglobin and film", List.of(hgb, film));
    }

    static Map<String, Object> test(String code, String name, List<Map<String, Object>> analytes) {
        Map<String, Object> t = new LinkedHashMap<>();
        t.put("code", code);
        t.put("name", name);
        t.put("specimenType", "EDTA whole blood");
        t.put("department", "Haematology");
        t.put("turnaroundMinutes", 60);
        t.put("active", true);
        t.put("analytes", analytes);
        return t;
    }

    static Map<String, Object> analyte(String code, String name, String type, String unit, Integer decimals,
                                       List<Map<String, Object>> ranges) {
        Map<String, Object> a = new LinkedHashMap<>();
        a.put("code", code);
        a.put("name", name);
        a.put("resultType", type);
        a.put("unit", unit);
        a.put("decimals", decimals);
        a.put("ranges", ranges);
        return a;
    }

    static Map<String, Object> range(String sex, Integer from, Integer to, String low, String high, String critLow,
                                     String critHigh) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("sex", sex);
        r.put("ageFromYears", from);
        r.put("ageToYears", to);
        r.put("low", low);
        r.put("high", high);
        r.put("criticalLow", critLow);
        r.put("criticalHigh", critHigh);
        return r;
    }

    JsonNode defineTest(String code) {
        return data(post("/api/v1/lab/tests", path, haemoglobinTest(code)));
    }

    /** What the consumer does when the clinical service's OrderPlaced arrives. */
    UUID order(UUID patient, String code, String priority) {
        UUID clinical = UUID.randomUUID();
        lab.receive(new IncomingOrder(clinical, UUID.randomUUID(), org, bole, patient, code, priority, doctorId,
                "Abebe Kebede", CLOCK.instant()));
        return jdbc.queryForObject("SELECT id FROM lab_orders WHERE clinical_order_id = ?", UUID.class, clinical);
    }

    /** Collected and received, ready for results. */
    UUID received(UUID patient, String code) {
        UUID id = order(patient, code, "ROUTINE");
        String barcode = data(collect(id, nurse)).at("/0/barcode").asText();
        data(post("/api/v1/lab/specimens/receive", tech, Map.of("barcode", barcode)));
        return id;
    }

    /** Collects one order after checking the patient's name and card. */
    ResponseEntity<String> collect(UUID order, String token) {
        UUID patient = jdbc.queryForObject("SELECT patient_id FROM lab_orders WHERE id = ?", UUID.class, order);
        return post("/api/v1/lab/collection", token, Map.of("patientId", patient, "orderIds", List.of(order),
                "identity", Map.of("nameConfirmed", true, "confirmedBy", "PATIENT", "cardNumber", PATIENTS.card(patient))));
    }

    static Map<String, Object> results(String hgb, String film, UUID replaces, String reason) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("results", List.of(Map.of("analyteCode", "HGB", "numericValue", hgb),
                Map.of("analyteCode", "FILM", "textValue", film)));
        body.put("replacesEntryId", replaces);
        body.put("amendmentReason", reason);
        return body;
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
