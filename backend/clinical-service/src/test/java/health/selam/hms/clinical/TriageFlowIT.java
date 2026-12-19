package health.selam.hms.clinical;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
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
 * Triage over HTTP, with signed tokens shaped as identity issues them, against
 * a real PostgreSQL. Patients are answered by a stub of the patient service.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class TriageFlowIT {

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
    String nurse;     // Meron, a nurse at Bole
    String doctor;    // reads triage, also records it
    String desk;      // a receptionist: neither
    String piassaNurse;

    @BeforeEach
    void world() {
        PATIENTS.down = false;
        org = UUID.randomUUID();
        bole = UUID.randomUUID();
        piassa = UUID.randomUUID();
        Instant seen = Instant.parse("2026-12-01T00:00:00Z");
        facilities.apply(new FacilityReference(bole, org, null, "BOLE", "Selam Bole", "HOSPITAL", "ACTIVE", ADDIS), seen);
        facilities.apply(new FacilityReference(piassa, org, null, "PIASSA", "Selam Piassa", "HOSPITAL", "ACTIVE", ADDIS),
                seen);
        nurse = token(UUID.randomUUID(), "Meron Tadesse", bole, List.of(bole), "NURSE", "triage.record", "queue.call");
        doctor = token(UUID.randomUUID(), "Abebe Kebede", bole, List.of(bole), "DOCTOR", "triage.record",
                "encounter.document", "queue.call");
        desk = token(UUID.randomUUID(), "Abeba", bole, List.of(bole), "RECEPTIONIST", "queue.manage");
        piassaNurse = token(UUID.randomUUID(), "Tsion", piassa, List.of(piassa), "NURSE", "triage.record");
    }

    @Test
    @DisplayName("A nurse records complaint, vitals and the level they chose; adult values are flagged, the queue is told")
    void recordsTriage() {
        UUID patient = PATIENTS.patient("ACTIVE", 41);
        UUID ticket = UUID.randomUUID();
        Map<String, Object> body = triage(patient, "ORANGE", "Fever and cough for three days");
        body.put("ticketId", ticket);
        body.put("painScore", 4);
        body.put("vitals", Map.of("temperature", 39.2, "pulse", 132, "respiration", 18, "systolic", 118,
                "diastolic", 76, "oxygenSaturation", 93, "weight", 61.5));

        ResponseEntity<String> created = post("/api/v1/triage", nurse, body);
        assertThat(created.getStatusCode()).as(created.getBody()).isEqualTo(HttpStatus.CREATED);
        assertThat(PATIENTS.lastAuthorization).as("asked the patient service as the nurse").startsWith("Bearer ");
        JsonNode t = data(created);
        assertThat(t.get("level").asText()).as("the nurse's level, unchanged").isEqualTo("ORANGE");
        assertThat(t.get("assessedByName").asText()).isEqualTo("Meron Tadesse");
        assertThat(t.get("assessedAt").asText()).isEqualTo("2027-01-04T05:10:00Z");
        assertThat(t.get("adultBands").asBoolean()).isTrue();
        assertThat(t.get("ticketId").asText()).isEqualTo(ticket.toString());
        Map<String, String> flags = new HashMap<>();
        Map<String, String> units = new HashMap<>();
        t.get("vitals").forEach(v -> {
            flags.put(v.get("kind").asText(), v.get("flag").isNull() ? "-" : v.get("flag").asText());
            units.put(v.get("kind").asText(), v.get("unit").asText() + " " + v.get("value").asText());
        });
        assertThat(flags).containsEntry("TEMPERATURE", "H").containsEntry("PULSE", "HH")
                .containsEntry("RESPIRATION", "-").containsEntry("OXYGEN_SATURATION", "L")
                .containsEntry("WEIGHT", "-").hasSize(7);
        assertThat(units).containsEntry("TEMPERATURE", "°C 39.2").containsEntry("WEIGHT", "kg 61.5")
                .containsEntry("SYSTOLIC_BP", "mmHg 118");

        // The event carries identifiers and the level, not the complaint or the measurements.
        List<Map<String, Object>> events = jdbc.queryForList("""
                SELECT event_type, aggregate_id, facility_id, payload::text AS payload FROM outbox_event
                WHERE aggregate_type = 'triage' AND organization_id = ?""", org);
        assertThat(events).hasSize(1);
        assertThat(events.get(0).get("event_type")).isEqualTo("TriageRecorded");
        assertThat(events.get(0).get("aggregate_id")).isEqualTo(patient);
        String payload = (String) events.get(0).get("payload");
        assertThat(payload).contains("\"level\": \"ORANGE\"").contains(ticket.toString())
                .contains("2027-01-04T05:10:00Z").doesNotContain("Fever").doesNotContain("39.2");

        // A reassessment is a new record; the newest comes first.
        CLOCK.set(NOW.plusSeconds(1200));
        post("/api/v1/triage", nurse, triage(patient, "RED", "Now drowsy"));
        JsonNode history = data(get("/api/v1/triage?patientId=" + patient, doctor));
        assertThat(history).extracting(h -> h.get("level").asText()).containsExactly("RED", "ORANGE");
        assertThat(data(get("/api/v1/triage/" + t.get("id").asText(), doctor)).get("chiefComplaint").asText())
                .isEqualTo("Fever and cough for three days");
        CLOCK.set(NOW);

        assertThatThrownBy(() -> jdbc.update("UPDATE triage_assessments SET triage_level = 'BLUE' WHERE id = ?::uuid",
                t.get("id").asText())).as("a recorded assessment cannot be changed").hasMessageContaining("append only");
        assertThatThrownBy(() -> jdbc.update("DELETE FROM triage_assessments WHERE id = ?::uuid", t.get("id").asText()))
                .hasMessageContaining("append only");
    }

    @Test
    @DisplayName("A child's or an unknown age's vitals are not flagged against adult bands")
    void noAdultBandsForChildren() {
        Map<String, Object> body = triage(PATIENTS.patient("ACTIVE", 6), "YELLOW", "Vomiting");
        body.put("vitals", Map.of("pulse", 128, "respiration", 30));
        JsonNode child = data(post("/api/v1/triage", nurse, body));
        assertThat(child.get("adultBands").asBoolean()).isFalse();
        child.get("vitals").forEach(v -> assertThat(v.get("flag").isNull()).isTrue());

        body = triage(PATIENTS.patient("ACTIVE", null), "GREEN", "Rash");
        body.put("vitals", Map.of("pulse", 140));
        assertThat(data(post("/api/v1/triage", nurse, body)).get("adultBands").asBoolean()).isFalse();
    }

    @Test
    @DisplayName("Impossible numbers, half a blood pressure, missing complaint or level, and the wrong patient are refused")
    void refusals() {
        UUID patient = PATIENTS.patient("ACTIVE", 30);
        assertThat(code(withVitals(patient, Map.of("temperature", 375)))).isEqualTo("VITAL_IMPLAUSIBLE");
        assertThat(read(withVitals(patient, Map.of("temperature", 375))).path("error").path("message").asText())
                .contains("25 to 45 °C");
        assertThat(code(withVitals(patient, Map.of("systolic", 120)))).isEqualTo("BLOOD_PRESSURE_INCOMPLETE");
        assertThat(code(withVitals(patient, Map.of("systolic", 80, "diastolic", 120))))
                .isEqualTo("BLOOD_PRESSURE_IMPLAUSIBLE");
        assertThat(code(post("/api/v1/triage", nurse, triage(patient, "ORANGE", " ")))).isEqualTo("VALIDATION_FAILED");
        assertThat(code(post("/api/v1/triage", nurse, triage(patient, "PURPLE", "Cough")))).isEqualTo("VALIDATION_FAILED");
        Map<String, Object> pain = triage(patient, "GREEN", "Cough");
        pain.put("painScore", 11);
        assertThat(code(post("/api/v1/triage", nurse, pain))).isEqualTo("VALIDATION_FAILED");

        assertThat(code(post("/api/v1/triage", nurse, triage(PATIENTS.patient("DECEASED", 70), "GREEN", "x"))))
                .isEqualTo("PATIENT_DECEASED");
        assertThat(code(post("/api/v1/triage", nurse, triage(PATIENTS.patient("MERGED", 70), "GREEN", "x"))))
                .isEqualTo("PATIENT_MERGED");
        assertThat(code(post("/api/v1/triage", nurse, triage(UUID.randomUUID(), "GREEN", "x"))))
                .isEqualTo("PATIENT_NOT_FOUND");
        assertThat(post("/api/v1/triage", nurse, triage(PATIENTS.atAnotherBranch(), "GREEN", "x")).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        PATIENTS.down = true;
        assertThat(post("/api/v1/triage", nurse, triage(patient, "GREEN", "x")).getStatusCode())
                .as("no triage without checking the patient").isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        PATIENTS.down = false;

        assertThat(post("/api/v1/triage", desk, triage(patient, "GREEN", "x")).getStatusCode())
                .as("a receptionist does not triage").isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(get("/api/v1/triage?patientId=" + patient, desk).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM triage_assessments WHERE organization_id = ?",
                Integer.class, org)).as("nothing refused was stored").isZero();
    }

    @Test
    @DisplayName("Another facility sees none of it; a closed or unknown facility triages no one")
    void isolation() {
        UUID patient = PATIENTS.patient("ACTIVE", 30);
        String id = data(post("/api/v1/triage", nurse, triage(patient, "GREEN", "Headache"))).get("id").asText();

        assertThat(get("/api/v1/triage/" + id, piassaNurse).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(data(get("/api/v1/triage?patientId=" + patient, piassaNurse))).isEmpty();
        String unassigned = token(UUID.randomUUID(), "x", piassa, List.of(bole), "NURSE", "triage.record");
        assertThat(get("/api/v1/triage/" + id, unassigned).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        String elsewhere = tokenIn(UUID.randomUUID(), UUID.randomUUID(), "x", bole, List.of(bole), "NURSE",
                "triage.record");
        assertThat(code(post("/api/v1/triage", elsewhere, triage(patient, "GREEN", "x")))).isEqualTo("FACILITY_NOT_KNOWN");
        assertThat(get("/api/v1/triage/" + id, elsewhere).getStatusCode()).as("another organisation")
                .isEqualTo(HttpStatus.NOT_FOUND);

        facilities.apply(new FacilityReference(bole, org, null, "BOLE", "Selam Bole", "HOSPITAL", "INACTIVE", ADDIS),
                Instant.parse("2026-12-05T00:00:00Z"));
        assertThat(code(post("/api/v1/triage", nurse, triage(patient, "GREEN", "x")))).isEqualTo("FACILITY_INACTIVE");
        assertThat(data(get("/api/v1/triage?patientId=" + patient, nurse))).as("its records stay readable").hasSize(1);
    }

    // ---------------------------------------------------------------------------------------------

    static Map<String, Object> triage(UUID patient, String level, String complaint) {
        Map<String, Object> body = new HashMap<>();
        body.put("patientId", patient);
        body.put("level", level);
        body.put("chiefComplaint", complaint);
        return body;
    }

    ResponseEntity<String> withVitals(UUID patient, Map<String, Object> vitals) {
        Map<String, Object> body = triage(patient, "GREEN", "Cough");
        body.put("vitals", vitals);
        return post("/api/v1/triage", nurse, body);
    }

    String token(UUID user, String name, UUID facility, List<UUID> allowed, String role, String... permissions) {
        return tokenIn(org, user, name, facility, allowed, role, permissions);
    }

    static String tokenIn(UUID organization, UUID user, String name, UUID facility, List<UUID> allowed, String role,
                          String... permissions) {
        RSAKey jwk = new RSAKey.Builder((RSAPublicKey) KEYS.getPublic()).privateKey(KEYS.getPrivate()).keyID("test")
                .build();
        NimbusJwtEncoder encoder = new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(jwk)));
        Instant now = Instant.now();
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(ISSUER).subject(user.toString()).issuedAt(now).expiresAt(now.plusSeconds(900))
                .claim("sid", UUID.randomUUID().toString())
                .claim("organization_id", organization.toString())
                .claim("facility_id", facility.toString())
                .claim("allowed_facilities", allowed.stream().map(UUID::toString).toList())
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
