package health.selam.hms.patient;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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
 * The full request path with signed tokens shaped exactly as the identity
 * service issues them: signature and issuer check, role mapping, tenant
 * context, and the organisation and facility rules in the service.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PatientAccessIT {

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
        registry.add("spring.kafka.listener.auto-startup", () -> "false");
    }

    /** Stands in for the identity service's key set, which is fetched over HTTP in a running system. */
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

    private static final UUID ORG = UUID.randomUUID();
    private static final UUID OTHER_ORG = UUID.randomUUID();
    private static final UUID BOLE = UUID.randomUUID();
    private static final UUID PIASSA = UUID.randomUUID();

    @Autowired
    private TestRestTemplate http;

    @Autowired
    private ObjectMapper json;

    @Autowired
    private FacilityReferences facilities;

    @BeforeEach
    void facilitiesKnown() {
        TestFacilities.open(facilities, ORG, BOLE, "BOLE");
        TestFacilities.open(facilities, ORG, PIASSA, "PIASSA");
    }

    @Test
    @DisplayName("No token, a token from another signer, or another issuer: all 401")
    void untrustedTokensAreRejected() throws Exception {
        assertThat(get("/api/v1/patients/search?term=ab", null).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        String forged = token(generator.generateKeyPair(), ISSUER, ORG, BOLE, List.of(BOLE), List.of("SUPER_ADMIN"));
        assertThat(get("/api/v1/patients/search?term=ab", forged).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        String wrongIssuer = token(KEYS, "http://elsewhere", ORG, BOLE, List.of(BOLE), List.of("RECEPTIONIST"));
        assertThat(get("/api/v1/patients/search?term=ab", wrongIssuer).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    @DisplayName("A token that may only enrol an authenticator is refused here, whatever roles it names")
    void enrolmentOnlyTokenIsRefused() {
        String only = token(KEYS, ISSUER, ORG, BOLE, List.of(BOLE), List.of("RECEPTIONIST"), true);
        assertThat(get("/api/v1/patients/search?term=ab", only).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        String full = token(KEYS, ISSUER, ORG, BOLE, List.of(BOLE), List.of("RECEPTIONIST"), false);
        assertThat(get("/api/v1/patients/search?term=ab", full).getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    @DisplayName("A receptionist at one branch registers a patient that a user at another branch cannot open")
    void facilityIsolation() {
        String boleReceptionist = token(KEYS, ISSUER, ORG, BOLE, List.of(BOLE), List.of("RECEPTIONIST"));
        String piassaNurse = token(KEYS, ISSUER, ORG, PIASSA, List.of(PIASSA), List.of("NURSE"));
        String bothBranches = token(KEYS, ISSUER, ORG, BOLE, List.of(BOLE, PIASSA), List.of("DOCTOR"));

        ResponseEntity<String> created = post("/api/v1/patients?acceptPossibleDuplicate=true", boleReceptionist,
                registration("Tsion", "Haile"));
        assertThat(created.getStatusCode()).as(created.getBody()).isEqualTo(HttpStatus.CREATED);
        String id = read(created).get("data").get("id").asText();

        assertThat(get("/api/v1/patients/" + id, boleReceptionist).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(get("/api/v1/patients/" + id, bothBranches).getStatusCode()).isEqualTo(HttpStatus.OK);

        ResponseEntity<String> otherBranch = get("/api/v1/patients/" + id, piassaNurse);
        assertThat(otherBranch.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(read(otherBranch).get("data").isNull()).as("no patient data in a refusal").isTrue();
    }

    @Test
    @DisplayName("A patient in one organisation does not exist for another organisation")
    void organisationIsolation() {
        String ours = token(KEYS, ISSUER, ORG, BOLE, List.of(BOLE), List.of("RECEPTIONIST"));
        String theirs = token(KEYS, ISSUER, OTHER_ORG, BOLE, List.of(BOLE), List.of("SUPER_ADMIN"));
        String id = read(post("/api/v1/patients?acceptPossibleDuplicate=true", ours,
                registration("Lidya", "Mekonnen"))).get("data").get("id").asText();

        ResponseEntity<String> crossTenant = get("/api/v1/patients/" + id, theirs);
        assertThat(crossTenant.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        JsonNode search = read(get("/api/v1/patients/search?term=Mekonnen", theirs)).get("data");
        assertThat(search.get("totalItems").asInt()).isZero();
    }

    @Test
    @DisplayName("Search finds a patient by a whole MRN, in any letter case, and only within the organisation")
    void searchByMedicalRecordNumber() {
        String ours = token(KEYS, ISSUER, ORG, BOLE, List.of(BOLE), List.of("RECEPTIONIST"));
        String theirs = token(KEYS, ISSUER, OTHER_ORG, BOLE, List.of(BOLE), List.of("SUPER_ADMIN"));
        JsonNode created = read(post("/api/v1/patients?acceptPossibleDuplicate=true", ours,
                registration("Bethlehem", "Asfaw"))).get("data");
        String mrn = null;
        for (JsonNode i : created.get("identifiers")) {
            if ("MRN".equals(i.get("type").asText())) mrn = i.get("value").asText();
        }
        assertThat(mrn).as("an MRN was issued").isNotNull();

        for (String term : List.of(mrn, mrn.toLowerCase())) {
            JsonNode found = read(get("/api/v1/patients/search?term=" + term, ours)).get("data");
            assertThat(found.get("totalItems").asInt()).as(term).isEqualTo(1);
            assertThat(found.get("items").get(0).get("id").asText()).isEqualTo(created.get("id").asText());
        }
        assertThat(read(get("/api/v1/patients/search?term=" + mrn, theirs)).get("data").get("totalItems").asInt())
                .as("another organisation's search").isZero();
    }

    @Test
    @DisplayName("A role without registration rights is refused with 403, not a server error")
    void roleIsEnforced() {
        String cashier = token(KEYS, ISSUER, ORG, BOLE, List.of(BOLE), List.of("CASHIER"));
        ResponseEntity<String> refused = post("/api/v1/patients", cashier, registration("Abel", "Tesfaye"));
        assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(read(refused).get("error").get("code").asText()).isEqualTo("ACCESS_DENIED");
    }

    @Test
    @DisplayName("Registering at a branch one is not assigned to is refused")
    void cannotRegisterAtAnotherBranch() {
        String boleReceptionist = token(KEYS, ISSUER, ORG, BOLE, List.of(BOLE), List.of("RECEPTIONIST"));
        Map<String, Object> body = registration("Nahom", "Girma");
        body.put("primaryFacilityId", PIASSA.toString());
        assertThat(post("/api/v1/patients", boleReceptionist, body).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    @DisplayName("Summaries for a list apply the branch rule to each patient and leave other organisations out")
    void summaries() {
        String boleDesk = token(KEYS, ISSUER, ORG, BOLE, List.of(BOLE), List.of("RECEPTIONIST"));
        String piassaDesk = token(KEYS, ISSUER, ORG, PIASSA, List.of(PIASSA), List.of("RECEPTIONIST"));
        String elsewhere = token(KEYS, ISSUER, OTHER_ORG, BOLE, List.of(BOLE), List.of("SUPER_ADMIN"));
        String bole = read(post("/api/v1/patients?acceptPossibleDuplicate=true", boleDesk,
                registration("Liya", "Bekele"))).get("data").get("id").asText();
        String piassa = read(post("/api/v1/patients?acceptPossibleDuplicate=true", piassaDesk,
                registration("Dawit", "Tesfaye"))).get("data").get("id").asText();
        Map<String, Object> both = Map.of("ids", List.of(bole, piassa, UUID.randomUUID().toString()));

        JsonNode atBole = read(post("/api/v1/patients/summaries", boleDesk, both)).get("data");
        assertThat(atBole).hasSize(2);
        for (JsonNode s : atBole) {
            if (s.get("id").asText().equals(bole)) {
                assertThat(s.get("restricted").asBoolean()).isFalse();
                assertThat(s.get("fullName").asText()).isEqualTo("Liya Bekele");
                assertThat(s.get("medicalRecordNumber").asText()).startsWith("BOLE-");
            } else {
                assertThat(s.get("restricted").asBoolean()).as("a Piassa record seen from Bole").isTrue();
                assertThat(s.get("fullName").isNull()).isTrue();
            }
        }
        assertThat(read(post("/api/v1/patients/summaries", elsewhere, both)).get("data")).isEmpty();
        assertThat(post("/api/v1/patients/summaries", boleDesk, Map.of()).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
    }

    private static Map<String, Object> registration(String first, String last) {
        Map<String, Object> body = new HashMap<>();
        body.put("firstName", first);
        body.put("lastName", last);
        body.put("dateOfBirth", "1990-05-17");
        body.put("dateOfBirthEstimated", false);
        body.put("sex", "FEMALE");
        body.put("preferredLanguage", "am");
        body.put("consentToShareAcrossBranches", true);
        body.put("consentToSms", false);
        return body;
    }

    static String token(KeyPair keys, String issuer, UUID org, UUID facility, List<UUID> allowed, List<String> roles) {
        return token(keys, issuer, org, facility, allowed, roles, false);
    }

    static String token(KeyPair keys, String issuer, UUID org, UUID facility, List<UUID> allowed, List<String> roles,
                        boolean enrolmentOnly) {
        RSAKey jwk = new RSAKey.Builder((RSAPublicKey) keys.getPublic()).privateKey(keys.getPrivate())
                .keyID("test").build();
        NimbusJwtEncoder encoder = new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(jwk)));
        Instant now = Instant.now();
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(issuer)
                .subject(UUID.randomUUID().toString())
                .issuedAt(now)
                .expiresAt(now.plusSeconds(600))
                .claim("sid", UUID.randomUUID().toString())
                .claim("organization_id", org.toString())
                .claim("facility_id", facility.toString())
                .claim("allowed_facilities", allowed.stream().map(UUID::toString).toList())
                .claim("roles", roles)
                .claim("permissions", List.of())
                .claim("mfa_enrolment_only", enrolmentOnly)
                .build();
        JwsHeader header = JwsHeader.with(SignatureAlgorithm.RS256).keyId("test").build();
        return encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
    }

    private ResponseEntity<String> get(String path, String token) {
        http.getRestTemplate().setRequestFactory(new JdkClientHttpRequestFactory());
        return http.exchange(path, HttpMethod.GET, new HttpEntity<>(headers(token)), String.class);
    }

    private ResponseEntity<String> post(String path, String token, Object body) {
        http.getRestTemplate().setRequestFactory(new JdkClientHttpRequestFactory());
        return http.exchange(path, HttpMethod.POST, new HttpEntity<>(body, headers(token)), String.class);
    }

    private static HttpHeaders headers(String token) {
        HttpHeaders h = new HttpHeaders();
        h.setContentType(MediaType.APPLICATION_JSON);
        if (token != null) {
            h.setBearerAuth(token);
        }
        return h;
    }

    private JsonNode read(ResponseEntity<String> response) {
        try {
            return json.readTree(response.getBody());
        } catch (Exception e) {
            throw new AssertionError("Not JSON: " + response.getBody(), e);
        }
    }
}
