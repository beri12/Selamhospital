package health.selam.hms.organization;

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
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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
 * The organisation service over HTTP, with tokens shaped as the identity
 * service issues them. Each test uses its own organisation, so they do not
 * depend on each other.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class OrganizationApiIT {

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
        // No broker in this test: fail fast instead of waiting on Kafka for every audit record.
        registry.add("spring.kafka.producer.properties.max.block.ms", () -> "50");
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

    static final LocalDate TODAY = LocalDate.now(ZoneId.of("Africa/Addis_Ababa"));

    @Autowired
    TestRestTemplate http;

    @Autowired
    ObjectMapper json;

    @Autowired
    JdbcTemplate jdbc;

    /** A signed-in person: who they are, where they work, what they may do. */
    record User(UUID id, UUID org, List<UUID> facilities, List<String> roles, List<String> permissions) {

        User at(UUID... facilityIds) {
            return new User(id, org, List.of(facilityIds), roles, permissions);
        }
    }

    static User orgAdmin(UUID org) {
        return new User(UUID.randomUUID(), org, List.of(), List.of("ORG_ADMIN"),
                List.of("facility.manage", "user.manage"));
    }

    static User hospitalAdmin(UUID org, UUID... facilities) {
        return new User(UUID.randomUUID(), org, List.of(facilities), List.of("HOSPITAL_ADMIN"),
                List.of("facility.manage", "tariff.manage"));
    }

    static User accountant(UUID org, UUID... facilities) {
        return new User(UUID.randomUUID(), org, List.of(facilities), List.of("ACCOUNTANT"),
                List.of("tariff.manage", "billing.approve", "billing.invoice"));
    }

    static User staff(UUID org, String role, UUID... facilities) {
        return new User(UUID.randomUUID(), org, List.of(facilities), List.of(role), List.of("patient.read"));
    }

    @Test
    @DisplayName("Organisation administrators set the profile and build the facility tree; others only read it")
    void profileAndFacilityTree() {
        UUID org = UUID.randomUUID();
        User admin = orgAdmin(org);

        ResponseEntity<String> missing = call(HttpMethod.GET, "/api/v1/organization", admin, null);
        assertThat(missing.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(code(missing)).isEqualTo("PROFILE_NOT_SET_UP");

        assertThat(call(HttpMethod.PUT, "/api/v1/organization", admin, profile("XYZ")).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(call(HttpMethod.PUT, "/api/v1/organization", admin, profile("ETB")).getStatusCode())
                .isEqualTo(HttpStatus.OK);

        UUID hospital = create(admin, facility("BOLE-H", "Selam Bole Hospital", "HOSPITAL", null));
        User hospitalAdmin = hospitalAdmin(org, hospital);
        ResponseEntity<String> refused = call(HttpMethod.PUT, "/api/v1/organization", hospitalAdmin, profile("ETB"));
        assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(code(refused)).isEqualTo("ACCESS_DENIED");

        ResponseEntity<String> duplicate = call(HttpMethod.POST, "/api/v1/facilities", admin,
                facility("BOLE-H", "Another", "HOSPITAL", null));
        assertThat(duplicate.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(code(duplicate)).isEqualTo("FACILITY_CODE_TAKEN");

        UUID branch = create(admin, facility("KALITY", "Kality branch", "BRANCH", hospital));
        ResponseEntity<String> underBranch = call(HttpMethod.POST, "/api/v1/facilities", admin,
                facility("KALITY-2", "Clinic under a branch", "CLINIC", branch));
        assertThat(code(underBranch)).isEqualTo("PARENT_NOT_HOSPITAL");
        ResponseEntity<String> nestedHospital = call(HttpMethod.POST, "/api/v1/facilities", admin,
                facility("H2", "Hospital under a hospital", "HOSPITAL", hospital));
        assertThat(code(nestedHospital)).isEqualTo("HOSPITAL_HAS_NO_PARENT");

        User nurse = staff(org, "NURSE", branch);
        JsonNode listed = read(call(HttpMethod.GET, "/api/v1/facilities", nurse, null)).path("data");
        assertThat(listed).hasSize(2);
        assertThat(read(call(HttpMethod.GET, "/api/v1/facilities/" + branch, nurse, null))
                .path("data").path("timeZone").asText()).isEqualTo("Africa/Addis_Ababa");
        assertThat(call(HttpMethod.POST, "/api/v1/facilities", nurse,
                facility("X", "Nurse's hospital", "HOSPITAL", null)).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        User outsider = orgAdmin(UUID.randomUUID());
        assertThat(read(call(HttpMethod.GET, "/api/v1/facilities", outsider, null)).path("data")).isEmpty();
        assertThat(call(HttpMethod.GET, "/api/v1/facilities/" + hospital, outsider, null).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.POST, "/api/v1/facilities/" + hospital + "/departments", outsider,
                department("OPD")).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        assertThat(jdbc.queryForObject(
                "select count(*) from outbox_event where organization_id = ? and event_type = 'FacilityRegistered'",
                Integer.class, org)).isEqualTo(2);
    }

    @Test
    @DisplayName("A hospital administrator manages their hospital and its branches, and nothing else")
    void hospitalAdministratorScope() {
        UUID org = UUID.randomUUID();
        User admin = orgAdmin(org);
        UUID bole = create(admin, facility("BOLE", "Bole Hospital", "HOSPITAL", null));
        UUID adama = create(admin, facility("ADAMA", "Adama Hospital", "HOSPITAL", null));
        User boleAdmin = hospitalAdmin(org, bole);

        UUID opd = create(boleAdmin, "/api/v1/facilities/" + bole + "/departments", department("OPD"));
        assertThat(call(HttpMethod.POST, "/api/v1/facilities/" + adama + "/departments", boleAdmin,
                department("OPD")).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(call(HttpMethod.POST, "/api/v1/facilities", boleAdmin,
                facility("NEWH", "New hospital", "HOSPITAL", null)).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        UUID branch = create(boleAdmin, facility("BOLE-B1", "Bole Bulbula branch", "BRANCH", bole));
        // A branch created under their hospital is theirs to manage, before identity assigns it.
        create(boleAdmin, "/api/v1/facilities/" + branch + "/departments", department("LAB"));

        User receptionist = staff(org, "RECEPTIONIST", bole);
        assertThat(call(HttpMethod.POST, "/api/v1/facilities/" + bole + "/departments", receptionist,
                department("PHARM")).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        UUID room = create(boleAdmin, "/api/v1/departments/" + opd + "/locations",
                Map.of("code", "OPD-1", "name", "Consultation room 1", "type", "CONSULTATION_ROOM"));
        ResponseEntity<String> taken = call(HttpMethod.POST, "/api/v1/departments/" + opd + "/locations", boleAdmin,
                Map.of("code", "OPD-1", "name", "Again", "type", "CONSULTATION_ROOM"));
        assertThat(code(taken)).isEqualTo("LOCATION_CODE_TAKEN");
        assertThat(read(call(HttpMethod.GET, "/api/v1/facilities/" + bole + "/locations", receptionist, null))
                .path("data")).hasSize(1);

        // Deactivation goes from the leaves up.
        assertThat(code(call(HttpMethod.POST, "/api/v1/departments/" + opd + "/deactivate", boleAdmin, null)))
                .isEqualTo("ACTIVE_LOCATIONS");
        assertThat(code(call(HttpMethod.POST, "/api/v1/facilities/" + bole + "/deactivate", admin, null)))
                .isEqualTo("ACTIVE_CHILDREN");
        assertThat(call(HttpMethod.POST, "/api/v1/locations/" + room + "/deactivate", boleAdmin, null)
                .getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(call(HttpMethod.POST, "/api/v1/departments/" + opd + "/deactivate", boleAdmin, null)
                .getStatusCode()).isEqualTo(HttpStatus.OK);
        ResponseEntity<String> inactiveDept = call(HttpMethod.POST, "/api/v1/departments/" + opd + "/locations",
                boleAdmin, Map.of("code", "OPD-2", "name", "Room 2", "type", "CONSULTATION_ROOM"));
        assertThat(code(inactiveDept)).isEqualTo("DEPARTMENT_INACTIVE");

        // Closing a branch publishes its whole state, so a consumer that has only this event still knows it.
        UUID lab = UUID.fromString(read(call(HttpMethod.GET, "/api/v1/facilities/" + branch + "/departments",
                admin, null)).path("data").get(0).path("id").asText());
        call(HttpMethod.POST, "/api/v1/departments/" + lab + "/deactivate", admin, null);
        assertThat(call(HttpMethod.POST, "/api/v1/facilities/" + branch + "/deactivate", admin, null)
                .getStatusCode()).isEqualTo(HttpStatus.OK);
        Map<String, Object> changed = jdbc.queryForMap("""
                SELECT event_version, payload->>'code' AS code, payload->>'status' AS status,
                       payload->>'type' AS type, payload->>'parentId' AS parent
                FROM outbox_event WHERE aggregate_id = ? AND event_type = 'FacilityChanged'
                ORDER BY occurred_at DESC LIMIT 1""", branch);
        assertThat(changed.get("event_version")).isEqualTo(2);
        assertThat(changed.get("status")).isEqualTo("INACTIVE");
        assertThat(changed.get("code")).isNotNull();
        assertThat(changed.get("type")).isNotNull();
        assertThat(changed.get("parent")).isEqualTo(bole.toString());

        // Departments too: created ACTIVE, then the deactivation, each with the whole state.
        List<Map<String, Object>> dept = jdbc.queryForList("""
                SELECT aggregate_type, payload->>'status' AS status, payload->>'facilityId' AS facility,
                       payload->>'code' AS code, payload->>'type' AS type
                FROM outbox_event WHERE aggregate_id = ? AND event_type = 'DepartmentChanged'
                ORDER BY occurred_at""", lab);
        assertThat(dept).extracting(m -> m.get("status")).containsExactly("ACTIVE", "INACTIVE");
        assertThat(dept.get(1).get("aggregate_type")).isEqualTo("department");
        assertThat(dept.get(1).get("facility")).isEqualTo(branch.toString());
        assertThat(dept.get(1).get("code")).isNotNull();
        assertThat(dept.get(1).get("type")).isNotNull();
    }

    @Test
    @DisplayName("A price takes effect only when someone other than its author approves it")
    void tariffsNeedASecondPerson() {
        UUID org = UUID.randomUUID();
        User admin = orgAdmin(org);
        UUID bole = create(admin, facility("BOLE", "Bole Hospital", "HOSPITAL", null));
        User maker = accountant(org, bole);
        User checker = accountant(org, bole);

        UUID consultation = create(maker, "/api/v1/catalogue/services",
                Map.of("code", "CONS-GP", "name", "General consultation", "category", "CONSULTATION"));

        // No profile, so no currency: pricing waits.
        ResponseEntity<String> noProfile = call(HttpMethod.POST, "/api/v1/catalogue/tariffs", maker,
                tariff(consultation, null, "150.00", "ETB", TODAY));
        assertThat(code(noProfile)).isEqualTo("PROFILE_NOT_SET_UP");
        call(HttpMethod.PUT, "/api/v1/organization", admin, profile("ETB"));

        assertThat(code(call(HttpMethod.POST, "/api/v1/catalogue/tariffs", maker,
                tariff(consultation, null, "150.00", "USD", TODAY)))).isEqualTo("CURRENCY_MISMATCH");
        assertThat(code(call(HttpMethod.POST, "/api/v1/catalogue/tariffs", maker,
                tariff(consultation, null, "150.00", "ETB", TODAY.minusDays(1))))).isEqualTo("BACKDATED_TARIFF");

        UUID first = create(maker, "/api/v1/catalogue/tariffs", tariff(consultation, null, "150.00", "ETB", TODAY));
        String price = "/api/v1/catalogue/price?serviceCode=CONS-GP&payerCategory=CASH";
        assertThat(code(call(HttpMethod.GET, price, maker, null))).isEqualTo("TARIFF_NOT_FOUND");

        ResponseEntity<String> selfApproval = call(HttpMethod.POST, "/api/v1/catalogue/tariffs/" + first + "/approve",
                maker, null);
        assertThat(selfApproval.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(code(selfApproval)).isEqualTo("SAME_PERSON");
        assertThat(call(HttpMethod.POST, "/api/v1/catalogue/tariffs/" + first + "/approve", checker, null)
                .getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(code(call(HttpMethod.POST, "/api/v1/catalogue/tariffs/" + first + "/approve", checker, null)))
                .isEqualTo("TARIFF_ALREADY_DECIDED");

        // Every attempt reached this service's outbox for the audit trail, refused ones included,
        // even though no broker is running and the refused attempts rolled back.
        List<Map<String, Object>> attempts = jdbc.queryForList("""
                SELECT payload->>'userId' AS user_id, payload->>'outcome' AS outcome
                FROM outbox_event
                WHERE aggregate_type = 'audit' AND payload->>'action' = 'TARIFF_APPROVE'
                  AND payload->>'resourceId' = ?
                ORDER BY occurred_at""", first.toString());
        assertThat(attempts).extracting(row -> row.get("outcome"))
                .containsExactly("DENIED", "SUCCEEDED", "FAILED");
        assertThat(attempts).extracting(row -> row.get("user_id"))
                .containsExactly(maker.id().toString(), checker.id().toString(), checker.id().toString());

        JsonNode orgPrice = read(call(HttpMethod.GET, price, maker, null)).path("data");
        assertThat(orgPrice.path("amount").decimalValue()).isEqualByComparingTo("150.00");
        assertThat(orgPrice.path("source").asText()).isEqualTo("ORGANIZATION");

        // A facility's own price wins at that facility only.
        UUID boleTariff = create(maker, "/api/v1/catalogue/tariffs", tariff(consultation, bole, "120.00", "ETB", TODAY));
        call(HttpMethod.POST, "/api/v1/catalogue/tariffs/" + boleTariff + "/approve", checker, null);
        JsonNode atBole = read(call(HttpMethod.GET, price + "&facilityId=" + bole, maker, null)).path("data");
        assertThat(atBole.path("amount").decimalValue()).isEqualByComparingTo("120.00");
        assertThat(atBole.path("source").asText()).isEqualTo("FACILITY");

        // An accountant at another hospital cannot price this one.
        UUID adama = create(admin, facility("ADAMA", "Adama Hospital", "HOSPITAL", null));
        User adamaAccountant = accountant(org, adama);
        assertThat(call(HttpMethod.POST, "/api/v1/catalogue/tariffs", adamaAccountant,
                tariff(consultation, bole, "100.00", "ETB", TODAY)).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        // A new price list from next month closes the current one the day before.
        LocalDate nextMonth = TODAY.plusDays(30);
        UUID second = create(maker, "/api/v1/catalogue/tariffs", tariff(consultation, null, "180.00", "ETB", nextMonth));
        call(HttpMethod.POST, "/api/v1/catalogue/tariffs/" + second + "/approve", checker, null);
        assertThat(read(call(HttpMethod.GET, price + "&on=" + nextMonth, maker, null))
                .path("data").path("amount").decimalValue()).isEqualByComparingTo("180.00");
        assertThat(read(call(HttpMethod.GET, price + "&on=" + nextMonth.minusDays(1), maker, null))
                .path("data").path("amount").decimalValue()).isEqualByComparingTo("150.00");
        JsonNode history = read(call(HttpMethod.GET, "/api/v1/catalogue/tariffs?serviceId=" + consultation
                + "&status=APPROVED", maker, null)).path("data");
        assertThat(history).hasSize(3);

        // An earlier start than an approved one is refused rather than reordering history.
        UUID between = create(maker, "/api/v1/catalogue/tariffs", tariff(consultation, null, "160.00", "ETB",
                TODAY.plusDays(10)));
        assertThat(code(call(HttpMethod.POST, "/api/v1/catalogue/tariffs/" + between + "/approve", checker, null)))
                .isEqualTo("TARIFF_OVERLAP");
        ResponseEntity<String> rejected = call(HttpMethod.POST, "/api/v1/catalogue/tariffs/" + between + "/reject",
                checker, Map.of("note", "Superseded by the new price list"));
        assertThat(read(rejected).path("data").path("status").asText()).isEqualTo("REJECTED");

        // Prices are for people who handle billing; the catalogue itself is open.
        User receptionist = staff(org, "RECEPTIONIST", bole);
        assertThat(call(HttpMethod.GET, price, receptionist, null).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(read(call(HttpMethod.GET, "/api/v1/catalogue/services", receptionist, null)).path("data"))
                .hasSize(1);

        assertThat(jdbc.queryForObject("select count(*) from outbox_event where organization_id = ? "
                + "and event_type in ('TariffApproved', 'TariffClosed')", Integer.class, org)).isEqualTo(4);
        // Billing labels a charge with the service's name, so the approval carries it.
        assertThat(jdbc.queryForList("select payload->>'serviceName' from outbox_event where organization_id = ? "
                + "and event_type = 'TariffApproved'", String.class, org)).containsOnly("General consultation");
        assertThat(jdbc.queryForObject("select count(*) from tariffs where decided_by = created_by",
                Integer.class)).isZero();
    }

    // Requests

    static Map<String, Object> profile(String currency) {
        Map<String, Object> body = new HashMap<>();
        body.put("legalName", "Selam Health Group PLC");
        body.put("displayName", "Selam Health");
        body.put("countryCode", "ET");
        body.put("defaultCurrency", currency);
        body.put("timeZone", "Africa/Addis_Ababa");
        return body;
    }

    static Map<String, Object> facility(String code, String name, String type, UUID parent) {
        Map<String, Object> body = new HashMap<>();
        body.put("code", code);
        body.put("name", name);
        body.put("type", type);
        body.put("parentId", parent);
        body.put("details", Map.of("city", "Addis Ababa", "subCity", "Bole"));
        return body;
    }

    static Map<String, Object> department(String code) {
        return Map.of("code", code, "name", code + " department", "type", "CLINICAL");
    }

    static Map<String, Object> tariff(UUID service, UUID facility, String amount, String currency, LocalDate from) {
        Map<String, Object> body = new HashMap<>();
        body.put("serviceId", service);
        body.put("facilityId", facility);
        body.put("payerCategory", "CASH");
        body.put("amount", amount);
        body.put("currency", currency);
        body.put("effectiveFrom", from.toString());
        body.put("reason", "2027 price list");
        return body;
    }

    // Plumbing

    UUID create(User user, Object facilityBody) {
        return create(user, "/api/v1/facilities", facilityBody);
    }

    UUID create(User user, String path, Object body) {
        ResponseEntity<String> response = call(HttpMethod.POST, path, user, body);
        assertThat(response.getStatusCode()).as(response.getBody()).isEqualTo(HttpStatus.CREATED);
        return UUID.fromString(read(response).path("data").path("id").asText());
    }

    ResponseEntity<String> call(HttpMethod method, String path, User user, Object body) {
        http.getRestTemplate().setRequestFactory(new JdkClientHttpRequestFactory());
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setBearerAuth(token(user));
        return http.exchange(path, method, new HttpEntity<>(body, headers), String.class);
    }

    static String token(User user) {
        RSAKey jwk = new RSAKey.Builder((RSAPublicKey) KEYS.getPublic()).privateKey(KEYS.getPrivate())
                .keyID("test").build();
        NimbusJwtEncoder encoder = new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(jwk)));
        Instant now = Instant.now();
        JwtClaimsSet.Builder claims = JwtClaimsSet.builder()
                .issuer(ISSUER)
                .subject(user.id().toString())
                .issuedAt(now)
                .expiresAt(now.plusSeconds(600))
                .claim("sid", UUID.randomUUID().toString())
                .claim("organization_id", user.org().toString())
                .claim("allowed_facilities", user.facilities().stream().map(UUID::toString).toList())
                .claim("roles", user.roles())
                .claim("permissions", user.permissions());
        if (!user.facilities().isEmpty()) {
            claims.claim("facility_id", user.facilities().get(0).toString());
        }
        JwsHeader header = JwsHeader.with(SignatureAlgorithm.RS256).keyId("test").build();
        return encoder.encode(JwtEncoderParameters.from(header, claims.build())).getTokenValue();
    }

    String code(ResponseEntity<String> response) {
        return read(response).path("error").path("code").asText();
    }

    JsonNode read(ResponseEntity<String> response) {
        try {
            return json.readTree(response.getBody());
        } catch (Exception e) {
            throw new AssertionError("Not JSON: " + response.getBody(), e);
        }
    }
}
