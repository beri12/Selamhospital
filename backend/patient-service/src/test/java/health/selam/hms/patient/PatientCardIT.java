package health.selam.hms.patient;

import static health.selam.hms.patient.PatientAccessIT.token;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import health.selam.hms.patient.domain.MasterIdentifier;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPublicKey;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import health.selam.hms.common.facility.FacilityReference;
import health.selam.hms.common.facility.FacilityReferences;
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
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * Printing patient cards and opening records from them, over HTTP. Each test
 * uses its own organisation and facilities, so MRN numbering starts afresh.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PatientCardIT {

    static final String ISSUER = "http://identity.test";
    static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");
    static final KeyPair KEYS;

    static {
        postgres.start();
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            KEYS = generator.generateKeyPair();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.kafka.producer.properties.max.block.ms", () -> "50");
        registry.add("spring.kafka.listener.auto-startup", () -> "false");
    }

    @TestConfiguration
    static class TestKeys {
        @Bean
        @Primary
        JwtDecoder testDecoder() {
            NimbusJwtDecoder decoder = NimbusJwtDecoder.withPublicKey((RSAPublicKey) KEYS.getPublic()).build();
            decoder.setJwtValidator(JwtValidators.createDefaultWithIssuer(ISSUER));
            return decoder;
        }
    }

    @Autowired
    TestRestTemplate http;

    @Autowired
    ObjectMapper json;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    FacilityReferences facilities;

    final UUID org = UUID.randomUUID();
    final UUID bole = UUID.randomUUID();
    final UUID piassa = UUID.randomUUID();

    @BeforeEach
    void facilitiesKnown() {
        TestFacilities.open(facilities, org, bole, "BOLE");
        TestFacilities.open(facilities, org, piassa, "PIASSA");
    }

    String at(UUID facility, String role) {
        return token(KEYS, ISSUER, org, facility, List.of(facility), List.of(role));
    }

    @Test
    @DisplayName("Registration needs a facility the organisation service has announced, and an open one")
    void registrationNeedsAKnownOpenFacility() {
        UUID unknown = UUID.randomUUID();
        assertThat(code(send(HttpMethod.POST, "/api/v1/patients", at(unknown, "RECEPTIONIST"),
                registration("Abel", "Mamo")))).isEqualTo("FACILITY_NOT_KNOWN");

        // Another organisation's facility is unknown here, even if the token names it.
        String borrowed = token(KEYS, ISSUER, UUID.randomUUID(), bole, List.of(bole), List.of("RECEPTIONIST"));
        assertThat(code(send(HttpMethod.POST, "/api/v1/patients", borrowed, registration("Abel", "Mamo"))))
                .isEqualTo("FACILITY_NOT_KNOWN");

        facilities.apply(new FacilityReference(piassa, org, null, "PIASSA", "Piassa hospital", "HOSPITAL",
                "INACTIVE", "Africa/Addis_Ababa"), java.time.Instant.parse("2026-06-01T00:00:00Z"));
        assertThat(code(send(HttpMethod.POST, "/api/v1/patients", at(piassa, "RECEPTIONIST"),
                registration("Abel", "Mamo")))).isEqualTo("FACILITY_INACTIVE");
    }

    @Test
    @DisplayName("The first card, then replacements that say why; each printing recorded and audited")
    void cardsAreIssuedAndReplaced() throws Exception {
        String reception = at(bole, "RECEPTIONIST");
        JsonNode patient = register(reception, "Tsion", "Haile");
        String id = patient.path("id").asText();
        String master = identifier(patient, "MASTER");
        assertThat(MasterIdentifier.classify(master)).isEqualTo(MasterIdentifier.Kind.CURRENT);

        assertThat(code(issue(reception, id, "LOST"))).isEqualTo("NO_CARD_YET");
        ResponseEntity<String> first = issue(reception, id, "FIRST");
        assertThat(first.getStatusCode()).as(first.getBody()).isEqualTo(HttpStatus.CREATED);
        JsonNode card = read(first).path("data");
        assertThat(card.path("issueNumber").asInt()).isEqualTo(1);
        assertThat(card.path("masterIdentifier").asText()).isEqualTo(master);
        assertThat(card.path("mrn").asText()).isEqualTo(identifier(patient, "MRN"));
        assertThat(card.path("mrnFacilityId").asText()).isEqualTo(bole.toString());
        assertThat(card.path("fullName").asText()).isEqualTo("Tsion Haile");
        assertThat(card.path("ageYears").isInt()).isTrue();

        assertThat(code(issue(reception, id, "FIRST"))).isEqualTo("CARD_ALREADY_ISSUED");
        assertThat(read(issue(reception, id, "DAMAGED")).path("data").path("issueNumber").asInt()).isEqualTo(2);
        assertThat(issue(reception, id, "STOLEN").getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        JsonNode history = read(get("/api/v1/patients/" + id + "/cards", reception)).path("data");
        assertThat(history).hasSize(2);
        assertThat(history.get(0).path("reason").asText()).isEqualTo("DAMAGED");
        assertThat(history.get(1).path("reason").asText()).isEqualTo("FIRST");

        // A doctor does not print cards; a receptionist at another branch cannot print this one.
        assertThat(issue(at(bole, "DOCTOR"), id, "LOST").getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(issue(at(piassa, "RECEPTIONIST"), id, "LOST").getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM patient_card_issues WHERE patient_id = ?::uuid",
                Long.class, id)).isEqualTo(2);

        // Every attempt is on its way to the audit trail, the refused ones included.
        List<String> outcomes = jdbc.queryForList("""
                SELECT payload->>'outcome' FROM outbox_event
                WHERE aggregate_type = 'audit' AND payload->>'action' = 'PATIENT_CARD_ISSUE'
                  AND payload->>'resourceId' = ? ORDER BY occurred_at""", String.class, id);
        assertThat(outcomes).containsExactly("FAILED", "SUCCEEDED", "FAILED", "SUCCEEDED", "DENIED");
    }

    @Test
    @DisplayName("A card number or an MRN opens the right record from any desk; old MRNs only where they were issued")
    void lookUpByCardNumber() throws Exception {
        String boleDesk = at(bole, "RECEPTIONIST");
        String piassaDesk = at(piassa, "RECEPTIONIST");
        JsonNode tsion = register(boleDesk, "Tsion", "Haile");
        JsonNode dawit = register(piassaDesk, "Dawit", "Bekele");
        String master = identifier(tsion, "MASTER");
        String boleMrn = identifier(tsion, "MRN");

        // Both branches number from one, but each MRN names its facility, so they never collide.
        assertThat(boleMrn).isEqualTo("BOLE-000001");
        assertThat(identifier(dawit, "MRN")).isEqualTo("PIASSA-000001");
        assertThat(lookedUp(boleDesk, boleMrn)).isEqualTo(tsion.path("id").asText());
        assertThat(lookedUp(boleDesk, "bole-000001")).isEqualTo(tsion.path("id").asText());
        // Typed at Piassa, the Bole MRN finds Tsion's record, and the usual branch rule decides.
        assertThat(get("/api/v1/patients/lookup?identifier=" + boleMrn, piassaDesk).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        String bothBranches = token(KEYS, ISSUER, org, piassa, List.of(bole, piassa), List.of("RECEPTIONIST"));
        assertThat(lookedUp(bothBranches, boleMrn)).isEqualTo(tsion.path("id").asText());
        assertThat(code(get("/api/v1/patients/lookup?identifier=KALITY-000001", boleDesk)))
                .isEqualTo("CARD_NUMBER_NOT_FOUND");
        assertThat(code(get("/api/v1/patients/lookup?identifier=Tsion", boleDesk))).isEqualTo("CARD_NUMBER_INVALID");

        assertThat(lookedUp(boleDesk, master)).isEqualTo(tsion.path("id").asText());
        assertThat(lookedUp(boleDesk, "  " + master.toLowerCase() + "\t")).isEqualTo(tsion.path("id").asText());
        JsonNode found = read(get("/api/v1/patients/lookup?identifier=" + master, boleDesk)).path("data");
        assertThat(found.path("matchedType").asText()).isEqualTo("MASTER");
        assertThat(found.path("patient").path("fullName").asText()).isEqualTo("Tsion Haile");

        // One character misread: refused, never resolved to someone else.
        char wrong = master.charAt(5) == '7' ? '8' : '7';
        String misread = master.substring(0, 5) + wrong + master.substring(6);
        ResponseEntity<String> refused = get("/api/v1/patients/lookup?identifier=" + misread, boleDesk);
        assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(code(refused)).isEqualTo("CARD_NUMBER_INVALID");

        // Another branch's patient: the card is recognised but not opened. Another organisation: unknown.
        assertThat(get("/api/v1/patients/lookup?identifier=" + master, piassaDesk).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        String stranger = token(KEYS, ISSUER, UUID.randomUUID(), bole, List.of(bole), List.of("RECEPTIONIST"));
        ResponseEntity<String> elsewhere = get("/api/v1/patients/lookup?identifier=" + master, stranger);
        assertThat(elsewhere.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(code(elsewhere)).isEqualTo("CARD_NUMBER_NOT_FOUND");

        // An MRN from before facility codes means something only where it was issued.
        jdbc.update("UPDATE patient_identifiers SET identifier_value = 'MRN-000001' WHERE identifier_value = ? "
                + "AND facility_id = ?::uuid", boleMrn, bole.toString());
        assertThat(lookedUp(boleDesk, "MRN-000001")).isEqualTo(tsion.path("id").asText());
        assertThat(code(get("/api/v1/patients/lookup?identifier=MRN-000001", piassaDesk)))
                .isEqualTo("CARD_NUMBER_NOT_FOUND");

        // A card printed before the check character existed still opens its record.
        jdbc.update("UPDATE patient_identifiers SET identifier_value = 'SLM-0A1B2C3D' "
                + "WHERE identifier_value = ? AND identifier_type = 'MASTER'", master);
        assertThat(lookedUp(boleDesk, "SLM-0A1B2C3D")).isEqualTo(tsion.path("id").asText());
    }

    @Test
    @DisplayName("An old card of a merged record opens the surviving record and cannot be reprinted")
    void mergedRecords() throws Exception {
        String desk = at(bole, "RECEPTIONIST");
        JsonNode survivor = register(desk, "Hana", "Tesfaye");
        JsonNode duplicate = register(desk, "Hanna", "Tesfaye");
        assertThat(issue(desk, duplicate.path("id").asText(), "FIRST").getStatusCode()).isEqualTo(HttpStatus.CREATED);

        Map<String, Object> merge = Map.of("survivingPatientId", survivor.path("id").asText(),
                "duplicatePatientId", duplicate.path("id").asText(), "reason", "Same person, name misspelled");
        ResponseEntity<String> merged = send(HttpMethod.POST, "/api/v1/patients/merge", at(bole, "MEDICAL_RECORDS"),
                merge);
        assertThat(merged.getStatusCode()).as(merged.getBody()).isEqualTo(HttpStatus.OK);

        JsonNode found = read(get("/api/v1/patients/lookup?identifier=" + identifier(duplicate, "MASTER"), desk))
                .path("data");
        assertThat(found.path("id").asText()).isEqualTo(survivor.path("id").asText());
        assertThat(found.path("mergedFromId").asText()).isEqualTo(duplicate.path("id").asText());
        assertThat(code(issue(desk, duplicate.path("id").asText(), "LOST"))).isEqualTo("PATIENT_MERGED");
    }

    // ---------------------------------------------------------------------------------------------

    JsonNode register(String token, String first, String last) {
        ResponseEntity<String> r = send(HttpMethod.POST, "/api/v1/patients?acceptPossibleDuplicate=true", token,
                registration(first, last));
        assertThat(r.getStatusCode()).as(r.getBody()).isEqualTo(HttpStatus.CREATED);
        return read(r).path("data");
    }

    static Map<String, Object> registration(String first, String last) {
        Map<String, Object> body = new HashMap<>();
        body.put("firstName", first);
        body.put("lastName", last);
        body.put("dateOfBirth", "1990-05-17");
        body.put("dateOfBirthEstimated", false);
        body.put("sex", "FEMALE");
        body.put("phone", "+2519" + (10000000 + (int) (Math.random() * 89999999)));
        body.put("consentToShareAcrossBranches", true);
        body.put("consentToSms", false);
        return body;
    }

    static String identifier(JsonNode patient, String type) {
        for (JsonNode i : patient.path("identifiers")) {
            if (type.equals(i.path("type").asText())) {
                return i.path("value").asText();
            }
        }
        throw new AssertionError("No " + type + " in " + patient);
    }

    String lookedUp(String token, String value) {
        ResponseEntity<String> r = get("/api/v1/patients/lookup?identifier=" + value, token); // encoded by the template
        assertThat(r.getStatusCode()).as(r.getBody()).isEqualTo(HttpStatus.OK);
        return read(r).path("data").path("id").asText();
    }

    ResponseEntity<String> issue(String token, String patientId, String reason) {
        return send(HttpMethod.POST, "/api/v1/patients/" + patientId + "/cards", token, Map.of("reason", reason));
    }

    ResponseEntity<String> get(String path, String token) {
        return send(HttpMethod.GET, path, token, null);
    }

    ResponseEntity<String> send(HttpMethod method, String path, String token, Object body) {
        http.getRestTemplate().setRequestFactory(new JdkClientHttpRequestFactory());
        HttpHeaders h = new HttpHeaders();
        h.setContentType(MediaType.APPLICATION_JSON);
        h.setBearerAuth(token);
        return http.exchange(path, method, new HttpEntity<>(body, h), String.class);
    }

    String code(ResponseEntity<String> r) {
        return read(r).path("error").path("code").asText();
    }

    JsonNode read(ResponseEntity<String> r) {
        try {
            return json.readTree(r.getBody());
        } catch (Exception e) {
            throw new AssertionError("Not JSON: " + r.getBody(), e);
        }
    }
}
