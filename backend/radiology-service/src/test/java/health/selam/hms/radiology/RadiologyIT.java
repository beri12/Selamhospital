package health.selam.hms.radiology;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import health.selam.hms.common.facility.FacilityReference;
import health.selam.hms.common.facility.FacilityReferences;
import health.selam.hms.radiology.exams.ExamDtos.IncomingOrder;
import health.selam.hms.radiology.exams.ExamService;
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
 * The radiology service over HTTP, with signed tokens shaped as identity
 * issues them, against a real PostgreSQL. Patients are answered by a stub of
 * the patient service. Orders arrive by calling the service the consumer
 * calls; the consumer itself is tested with a broker in ClinicalOrdersIT.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(RadiologyIT.TestBeans.class)
abstract class RadiologyIT {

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
    @Autowired ExamService exams;

    UUID org;
    UUID bole;
    UUID piassa;
    UUID doctorId;
    String radiographer;  // books, receives the patient, scans
    String radiologist;   // reports, and keeps the catalogue
    String radiologist2;  // a second radiologist
    String doctor;        // orders, reads and reviews
    String nurse;         // reads exams for her ward's patients
    String admin;         // keeps the catalogue, does not report
    String piassaGrapher; // a radiographer at another branch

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
        radiographer = token(UUID.randomUUID(), "Hana Tesfaye", bole, "RADIOGRAPHER", "patient.read",
                "imaging.perform");
        radiologist = token(UUID.randomUUID(), "Dr Meron Asfaw", bole, "RADIOLOGIST", "patient.read",
                "imaging.perform", "imaging.report", "imaging.catalogue.manage");
        radiologist2 = token(UUID.randomUUID(), "Dr Samuel Tadesse", bole, "RADIOLOGIST", "patient.read",
                "imaging.perform", "imaging.report", "imaging.catalogue.manage");
        doctor = token(doctorId, "Abebe Kebede", bole, "DOCTOR", "order.place", "encounter.document", "encounter.sign");
        nurse = token(UUID.randomUUID(), "Tigist Alemu", bole, "NURSE", "encounter.document");
        admin = token(UUID.randomUUID(), "Selam Admin", bole, "HOSPITAL_ADMIN", "imaging.catalogue.manage");
        piassaGrapher = token(UUID.randomUUID(), "Sara", piassa, "RADIOGRAPHER", "imaging.perform");
    }

    // ---------------------------------------------------------------------------------------------

    static Map<String, Object> procedure(String code, String name, String modality, String contrast) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("code", code);
        p.put("name", name);
        p.put("modality", modality);
        p.put("bodyPart", "Head");
        p.put("contrast", contrast);
        p.put("durationMinutes", 20);
        p.put("preparation", null);
        p.put("active", true);
        return p;
    }

    JsonNode define(String code, String modality, String contrast) {
        return data(post("/api/v1/radiology/procedures", radiologist, procedure(code, code + " exam", modality, contrast)));
    }

    /** What the consumer does when the clinical service's OrderPlaced arrives. */
    UUID order(UUID patient, String code, String priority) {
        UUID clinical = UUID.randomUUID();
        exams.receive(new IncomingOrder(clinical, UUID.randomUUID(), org, bole, patient, code, priority, doctorId,
                "Abebe Kebede", CLOCK.instant(), "Fall from height; exclude fracture"));
        return jdbc.queryForObject("SELECT id FROM imaging_exams WHERE clinical_order_id = ?", UUID.class, clinical);
    }

    JsonNode schedule(UUID exam, String token) {
        return data(post("/api/v1/radiology/exams/" + exam + "/schedule", token,
                Map.of("scheduledAt", NOW.plusSeconds(3600).toString(), "room", "CT 1")));
    }

    /** Booked, arrived and started. */
    UUID scanning(UUID patient, String code) {
        UUID id = order(patient, code, "ROUTINE");
        schedule(id, radiographer);
        data(post("/api/v1/radiology/exams/" + id + "/arrive", radiographer, Map.of("identityConfirmed", true)));
        data(post("/api/v1/radiology/exams/" + id + "/start", radiographer, null));
        return id;
    }

    static Map<String, Object> contrast(String reaction, String notes) {
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("agent", "Iohexol 350");
        c.put("dose", "80");
        c.put("unit", "mL");
        c.put("route", "IV");
        c.put("reaction", reaction);
        c.put("reactionNotes", notes);
        return c;
    }

    static Map<String, Object> draft(String findings, String impression, Long version) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("findings", findings);
        d.put("impression", impression);
        d.put("version", version);
        return d;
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
