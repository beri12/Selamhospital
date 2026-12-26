package health.selam.hms.identity;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import health.selam.hms.common.facility.FacilityReference;
import health.selam.hms.common.facility.FacilityReferences;
import health.selam.hms.identity.security.Totp;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * The identity service over real HTTP against a real PostgreSQL, from an empty
 * database through bootstrap, first sign-in and the rules that keep accounts
 * safe.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class IdentityApiIT {

    private static final String ORG = "ADDIS-GH";
    private static final String ADMIN = "platform.admin";
    private static final String ADMIN_INITIAL = "initial bootstrap secret 2026";
    private static final String ADMIN_PASSWORD = "a long admin pass phrase";
    private static final UUID BOLE = UUID.randomUUID();
    private static final UUID PIASSA = UUID.randomUUID();
    private static final UUID KALITY = UUID.randomUUID();   // closed
    private static final UUID ELSEWHERE = UUID.randomUUID(); // another organisation's
    private static final Instant SEEDED = Instant.parse("2026-01-01T00:00:00Z");

    // Started here rather than by the extension: with one test instance per class,
    // Spring builds the context before the extension would start the container.
    static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    static {
        postgres.start();
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("selam.identity.keys.allow-ephemeral", () -> "true");
        // No broker in this test: fail fast instead of waiting on Kafka for every audit record.
        registry.add("spring.kafka.producer.properties.max.block.ms", () -> "50");
        // Facilities are seeded below; FacilityEventsIT covers them arriving from Kafka.
        registry.add("spring.kafka.listener.auto-startup", () -> "false");
        registry.add("selam.identity.bootstrap.organization-code", () -> ORG);
        registry.add("selam.identity.bootstrap.organization-name", () -> "Addis General Hospital Group");
        registry.add("selam.identity.bootstrap.admin-username", () -> ADMIN);
        registry.add("selam.identity.bootstrap.admin-password", () -> ADMIN_INITIAL);
    }

    @Autowired
    private TestRestTemplate http;

    @Autowired
    private ObjectMapper json;

    @Autowired
    private FacilityReferences facilities;

    @Autowired
    private JdbcTemplate jdbc;

    private String adminToken;

    private UUID orgId;

    @BeforeAll
    void noRedirects() {
        // HttpURLConnection cannot read a 401 body; the java.net.http client can.
        http.getRestTemplate().setRequestFactory(new org.springframework.http.client.JdkClientHttpRequestFactory());
    }

    @BeforeAll
    void facilities() {
        orgId = jdbc.queryForObject("SELECT id FROM organizations_ref WHERE code = ?", UUID.class, ORG);
        facility(BOLE, orgId, "BOLE", "ACTIVE", SEEDED);
        facility(PIASSA, orgId, "PIASSA", "ACTIVE", SEEDED);
        facility(KALITY, orgId, "KALITY", "INACTIVE", SEEDED);
        facility(ELSEWHERE, UUID.randomUUID(), "OTHER", "ACTIVE", SEEDED);
    }

    @Test
    @Order(1)
    @DisplayName("The public key set is published without authentication")
    void jwksIsPublic() {
        ResponseEntity<String> response = http.getForEntity("/.well-known/jwks.json", String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode key = read(response).get("keys").get(0);
        assertThat(key.get("kty").asText()).isEqualTo("RSA");
        assertThat(key.has("d")).as("private exponent must never be published").isFalse();
    }

    @Test
    @Order(2)
    @DisplayName("The bootstrap administrator must choose a new password before the first sign-in")
    void firstSignInRequiresPasswordChange() {
        ResponseEntity<String> refused = login(ADMIN, ADMIN_INITIAL, null);
        assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(code(refused)).isEqualTo("PASSWORD_CHANGE_REQUIRED");

        ResponseEntity<String> weak = post("/api/v1/auth/password/expired", null, Map.of(
                "organizationCode", ORG, "username", ADMIN, "currentPassword", ADMIN_INITIAL, "newPassword", "short"));
        assertThat(code(weak)).isEqualTo("WEAK_PASSWORD");

        ResponseEntity<String> changed = post("/api/v1/auth/password/expired", null, Map.of(
                "organizationCode", ORG, "username", ADMIN, "currentPassword", ADMIN_INITIAL,
                "newPassword", ADMIN_PASSWORD));
        assertThat(changed.getStatusCode()).isEqualTo(HttpStatus.OK);

        ResponseEntity<String> ok = login(ADMIN, ADMIN_PASSWORD, null);
        assertThat(ok.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode data = read(ok).get("data");
        adminToken = data.get("accessToken").asText();
        assertThat(data.get("refreshToken").asText()).isNotBlank();
        assertThat(data.get("user").get("roles").toString()).contains("SUPER_ADMIN");
        assertThat(login(ADMIN, ADMIN_INITIAL, null).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    @Order(3)
    @DisplayName("Wrong organisation, unknown user and wrong password all get the same answer")
    void credentialErrorsAreIndistinguishable() {
        ResponseEntity<String> badOrg = post("/api/v1/auth/login", null,
                Map.of("organizationCode", "NO-SUCH", "username", ADMIN, "password", ADMIN_PASSWORD));
        ResponseEntity<String> badUser = login("nobody.here", ADMIN_PASSWORD, null);
        assertThat(badOrg.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(badUser.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(message(badOrg)).isEqualTo(message(badUser));
    }

    @Test
    @Order(4)
    @DisplayName("An administrator creates a receptionist who signs in at the assigned branch")
    void createAndSignInStaff() {
        String password = createUserAndActivate(adminToken, "hanna.reception", List.of("RECEPTIONIST"),
                List.of(BOLE), BOLE);
        ResponseEntity<String> signedIn = login("hanna.reception", password, null);
        JsonNode user = read(signedIn).get("data").get("user");
        assertThat(user.get("facilityId").asText()).isEqualTo(BOLE.toString());
        assertThat(user.get("permissions").toString()).contains("patient.register").doesNotContain("user.manage");

        String token = read(signedIn).get("data").get("accessToken").asText();
        ResponseEntity<String> me = get("/api/v1/auth/me", token);
        assertThat(read(me).get("data").get("username").asText()).isEqualTo("hanna.reception");

        ResponseEntity<String> denied = get("/api/v1/users", token);
        assertThat(denied.getStatusCode()).as("a permission check denial is 403, not 500")
                .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(code(denied)).isEqualTo("ACCESS_DENIED");

        ResponseEntity<String> otherBranch = post("/api/v1/auth/login", null, Map.of("organizationCode", ORG,
                "username", "hanna.reception", "password", password, "facilityId", PIASSA.toString()));
        assertThat(code(otherBranch)).isEqualTo("FACILITY_NOT_ASSIGNED");
    }

    @Test
    @Order(5)
    @DisplayName("Five wrong passwords lock the account, and an administrator can unlock it")
    void lockout() {
        String password = createUserAndActivate(adminToken, "dawit.lab", List.of("LAB_TECHNICIAN"),
                List.of(BOLE), BOLE);
        for (int i = 0; i < 4; i++) {
            assertThat(code(login("dawit.lab", "wrong password number " + i, null))).isEqualTo("INVALID_CREDENTIALS");
        }
        ResponseEntity<String> fifth = login("dawit.lab", "wrong password again", null);
        assertThat(fifth.getStatusCode()).isEqualTo(HttpStatus.LOCKED);
        assertThat(code(login("dawit.lab", password, null))).as("even the right password is refused while locked")
                .isEqualTo("ACCOUNT_LOCKED");

        String userId = userIdOf("dawit.lab");
        assertThat(post("/api/v1/users/" + userId + "/unlock", adminToken, Map.of()).getStatusCode())
                .isEqualTo(HttpStatus.OK);
        assertThat(login("dawit.lab", password, null).getStatusCode()).isEqualTo(HttpStatus.OK);

        ResponseEntity<String> history = get("/api/v1/users/" + userId + "/login-history", adminToken);
        assertThat(read(history).get("data").get("totalItems").asInt()).isGreaterThanOrEqualTo(7);
    }

    @Test
    @Order(6)
    @DisplayName("A refresh token works once; presenting it again ends the session for everyone holding it")
    void refreshRotationAndReuseDetection() {
        String password = createUserAndActivate(adminToken, "sara.nurse", List.of("NURSE"), List.of(BOLE), BOLE);
        JsonNode first = read(login("sara.nurse", password, null)).get("data");
        String r1 = first.get("refreshToken").asText();

        JsonNode second = read(post("/api/v1/auth/refresh", null, Map.of("refreshToken", r1))).get("data");
        String r2 = second.get("refreshToken").asText();
        assertThat(r2).isNotEqualTo(r1);
        assertThat(second.get("accessToken").asText()).isNotEqualTo(first.get("accessToken").asText());

        ResponseEntity<String> replay = post("/api/v1/auth/refresh", null, Map.of("refreshToken", r1));
        assertThat(replay.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(code(post("/api/v1/auth/refresh", null, Map.of("refreshToken", r2))))
                .as("the legitimate holder's newer token is revoked too").isEqualTo("INVALID_REFRESH_TOKEN");
    }

    @Test
    @Order(7)
    @DisplayName("Signing out revokes the session's refresh token")
    void logoutRevokesRefresh() {
        String password = createUserAndActivate(adminToken, "meron.cashier", List.of("CASHIER"), List.of(BOLE), BOLE);
        JsonNode session = read(login("meron.cashier", password, null)).get("data");
        assertThat(post("/api/v1/auth/logout", session.get("accessToken").asText(), Map.of()).getStatusCode())
                .isEqualTo(HttpStatus.OK);
        assertThat(code(post("/api/v1/auth/refresh", null, Map.of("refreshToken", session.get("refreshToken").asText()))))
                .isEqualTo("INVALID_REFRESH_TOKEN");
    }

    @Test
    @Order(8)
    @DisplayName("Once an authenticator is confirmed, sign-in needs a code and a code works only once")
    void totpEnrolmentAndSignIn() throws Exception {
        String password = createUserAndActivate(adminToken, "dr.yonas", List.of("DOCTOR"), List.of(BOLE), BOLE);
        String token = read(login("dr.yonas", password, null)).get("data").get("accessToken").asText();

        String secret = read(post("/api/v1/auth/mfa/totp", token, Map.of())).get("data").get("secret").asText();
        assertThat(code(post("/api/v1/auth/mfa/totp/confirm", token, Map.of("code", "000000"))))
                .isEqualTo("MFA_INVALID");
        long step = Totp.stepAt(Instant.now());
        assertThat(post("/api/v1/auth/mfa/totp/confirm", token, Map.of("code", Totp.codeAt(secret, step)))
                .getStatusCode()).isEqualTo(HttpStatus.OK);

        assertThat(code(login("dr.yonas", password, null))).isEqualTo("MFA_REQUIRED");
        // The confirmation consumed the current step; the next step's code is valid within the drift window.
        String next = Totp.codeAt(secret, step + 1);
        ResponseEntity<String> withCode = login("dr.yonas", password, next);
        assertThat(withCode.getStatusCode()).isEqualTo(HttpStatus.OK);
        String accessToken = read(withCode).get("data").get("accessToken").asText();
        String payload = new String(java.util.Base64.getUrlDecoder().decode(accessToken.split("\\.")[1]));
        assertThat(json.readTree(payload).get("amr").toString()).contains("otp");

        assertThat(code(login("dr.yonas", password, next))).as("a code cannot be replayed").isEqualTo("MFA_INVALID");
    }

    @Test
    @Order(9)
    @DisplayName("A hospital administrator cannot grant higher roles or facilities they do not hold")
    void privilegeEscalationIsRefused() {
        String password = createUserAndActivate(adminToken, "tigist.hadmin", List.of("HOSPITAL_ADMIN"),
                List.of(BOLE), BOLE);
        String token = read(login("tigist.hadmin", password, null)).get("data").get("accessToken").asText();

        ResponseEntity<String> higherRole = post("/api/v1/users", token, user("x.orgadmin", List.of("ORG_ADMIN"),
                List.of(BOLE), BOLE));
        assertThat(higherRole.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        ResponseEntity<String> otherFacility = post("/api/v1/users", token, user("x.nurse", List.of("NURSE"),
                List.of(PIASSA), PIASSA));
        assertThat(otherFacility.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        ResponseEntity<String> allowed = post("/api/v1/users", token, user("x.nurse2", List.of("NURSE"),
                List.of(BOLE), BOLE));
        assertThat(allowed.getStatusCode()).isEqualTo(HttpStatus.CREATED);

        String adminId = userIdOf(ADMIN);
        ResponseEntity<String> suspendSuperior = post("/api/v1/users/" + adminId + "/suspend", token,
                Map.of("reason", "attempt"));
        assertThat(suspendSuperior.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    @Order(10)
    @DisplayName("Suspending an account ends its sessions and blocks sign-in")
    void suspensionEndsSessions() {
        String password = createUserAndActivate(adminToken, "kebede.pharm", List.of("PHARMACIST"),
                List.of(BOLE), BOLE);
        String refresh = read(login("kebede.pharm", password, null)).get("data").get("refreshToken").asText();
        String id = userIdOf("kebede.pharm");
        assertThat(post("/api/v1/users/" + id + "/suspend", adminToken, Map.of("reason", "left the hospital"))
                .getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(code(post("/api/v1/auth/refresh", null, Map.of("refreshToken", refresh))))
                .isEqualTo("INVALID_REFRESH_TOKEN");
        assertThat(code(login("kebede.pharm", password, null))).isEqualTo("ACCOUNT_SUSPENDED");
    }

    @Test
    @Order(11)
    @DisplayName("Validation errors name the field and never echo the password")
    void validation() {
        ResponseEntity<String> response = post("/api/v1/auth/login", null,
                Map.of("organizationCode", ORG, "username", "", "password", "secret value 123"));
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).contains("username").doesNotContain("secret value 123");
    }

    @Test
    @Order(12)
    @DisplayName("A user covering two branches switches facility; the old refresh token stops working")
    void switchFacility() {
        String password = createUserAndActivate(adminToken, "yonas.doctor", List.of("DOCTOR"),
                List.of(BOLE, PIASSA), BOLE);
        JsonNode atBole = read(login("yonas.doctor", password, null)).get("data");
        assertThat(atBole.get("user").get("facilityId").asText()).isEqualTo(BOLE.toString());
        String token = atBole.get("accessToken").asText();

        ResponseEntity<String> moved = post("/api/v1/auth/facility", token, Map.of("facilityId", PIASSA.toString()));
        assertThat(moved.getStatusCode()).as(moved.getBody()).isEqualTo(HttpStatus.OK);
        JsonNode atPiassa = read(moved).get("data");
        assertThat(atPiassa.get("user").get("facilityId").asText()).isEqualTo(PIASSA.toString());
        assertThat(atPiassa.get("user").get("sessionId").asText())
                .isEqualTo(atBole.get("user").get("sessionId").asText());

        String newToken = atPiassa.get("accessToken").asText();
        assertThat(read(get("/api/v1/auth/me", newToken)).get("data").get("username").asText())
                .isEqualTo("yonas.doctor");
        assertThat(code(post("/api/v1/auth/refresh", null, Map.of("refreshToken", atBole.get("refreshToken").asText()))))
                .isEqualTo("INVALID_REFRESH_TOKEN");
        JsonNode refreshed = read(post("/api/v1/auth/refresh", null,
                Map.of("refreshToken", atPiassa.get("refreshToken").asText()))).get("data");
        assertThat(refreshed.get("user").get("facilityId").asText()).as("the session stays at the new facility")
                .isEqualTo(PIASSA.toString());

        ResponseEntity<String> elsewhere = post("/api/v1/auth/facility", newToken,
                Map.of("facilityId", UUID.randomUUID().toString()));
        assertThat(elsewhere.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(code(elsewhere)).isEqualTo("FACILITY_NOT_ASSIGNED");
    }

    @Test
    @Order(14)
    @DisplayName("Only known, open facilities of the organisation can be assigned; a closed one leaves the token")
    void facilityChecks() throws Exception {
        assertThat(code(post("/api/v1/users", adminToken,
                user("f.unknown", List.of("NURSE"), List.of(UUID.randomUUID()), null))))
                .isEqualTo("FACILITY_NOT_KNOWN");
        assertThat(code(post("/api/v1/users", adminToken,
                user("f.foreign", List.of("NURSE"), List.of(ELSEWHERE), null))))
                .as("another organisation's facility").isEqualTo("FACILITY_NOT_KNOWN");
        ResponseEntity<String> closed = post("/api/v1/users", adminToken,
                user("f.closed", List.of("NURSE"), List.of(BOLE, KALITY), BOLE));
        assertThat(closed.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(code(closed)).isEqualTo("FACILITY_INACTIVE");
        assertThat(userExists("f.closed")).as("nothing half created").isFalse();

        String password = createUserAndActivate(adminToken, "meron.nurse", List.of("NURSE"),
                List.of(BOLE, PIASSA), BOLE);
        JsonNode signedIn = read(login("meron.nurse", password, null)).get("data");
        assertThat(signedIn.get("user").get("facilityId").asText()).isEqualTo(BOLE.toString());
        assertThat(claim(signedIn, "allowed_facilities")).containsExactlyInAnyOrder(BOLE.toString(), PIASSA.toString());

        // Bole closes. At the next refresh the session moves to Piassa and Bole leaves the token.
        facility(BOLE, orgId, "BOLE", "INACTIVE", SEEDED.plusSeconds(60));
        JsonNode refreshed = read(post("/api/v1/auth/refresh", null,
                Map.of("refreshToken", signedIn.get("refreshToken").asText()))).get("data");
        assertThat(refreshed.get("user").get("facilityId").asText()).isEqualTo(PIASSA.toString());
        assertThat(claim(refreshed, "allowed_facilities")).containsExactly(PIASSA.toString());
        assertThat(claim(refreshed, "facility_id")).containsExactly(PIASSA.toString());
        assertThat(refreshed.get("user").get("allowedFacilities").toString()).doesNotContain(BOLE.toString());
        String token = refreshed.get("accessToken").asText();

        ResponseEntity<String> switchBack = post("/api/v1/auth/facility", token, Map.of("facilityId", BOLE.toString()));
        assertThat(switchBack.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(code(switchBack)).isEqualTo("FACILITY_INACTIVE");
        Map<String, Object> atBole = new HashMap<>(Map.of("organizationCode", ORG, "username", "meron.nurse",
                "password", password, "facilityId", BOLE.toString()));
        assertThat(code(post("/api/v1/auth/login", null, atBole))).isEqualTo("FACILITY_INACTIVE");
        assertThat(read(login("meron.nurse", password, null)).get("data").get("user").get("facilityId").asText())
                .as("the primary is closed, so sign-in picks the other").isEqualTo(PIASSA.toString());

        // The assignment stays, so access can still be narrowed around it; adding a closed facility cannot.
        String id = userIdOf("meron.nurse");
        ResponseEntity<String> narrowed = put("/api/v1/users/" + id + "/facilities", adminToken,
                facilitiesBody(List.of(BOLE), BOLE));
        assertThat(narrowed.getStatusCode()).as(narrowed.getBody()).isEqualTo(HttpStatus.OK);
        assertThat(code(put("/api/v1/users/" + id + "/facilities", adminToken,
                facilitiesBody(List.of(BOLE, KALITY), BOLE)))).isEqualTo("FACILITY_INACTIVE");
        assertThat(code(put("/api/v1/users/" + id + "/facilities", adminToken,
                facilitiesBody(List.of(BOLE, PIASSA), PIASSA)))).as("back to Piassa as primary").isNull();
        assertThat(code(put("/api/v1/users/" + id + "/facilities", adminToken,
                facilitiesBody(List.of(BOLE, PIASSA), BOLE)))).as("a closed facility cannot become primary")
                .isEqualTo("FACILITY_INACTIVE");

        // Bole reopens: access returns with no one reassigning staff.
        facility(BOLE, orgId, "BOLE", "ACTIVE", SEEDED.plusSeconds(120));
        JsonNode reopened = read(login("meron.nurse", password, null)).get("data");
        assertThat(claim(reopened, "allowed_facilities")).containsExactlyInAnyOrder(BOLE.toString(), PIASSA.toString());

        // Every change publishes the whole directory entry, the last one with both facilities and Piassa as primary.
        List<Map<String, Object>> staff = jdbc.queryForList("""
                SELECT aggregate_type, payload->>'fullName' AS name, payload->>'status' AS status,
                       payload->'roles' AS roles, payload->'facilityIds' AS facilities
                FROM outbox_event WHERE aggregate_id = ?::uuid AND event_type = 'StaffChanged'
                ORDER BY occurred_at""", id);
        assertThat(staff).hasSize(3); // created, then the two accepted facility changes
        Map<String, Object> last = staff.get(2);
        assertThat(last.get("aggregate_type")).isEqualTo("staff");
        assertThat(last.get("name")).isEqualTo("meron nurse");
        assertThat(last.get("roles").toString()).isEqualTo("[\"NURSE\"]");
        assertThat(last.get("facilities").toString()).contains(BOLE.toString(), PIASSA.toString());
        assertThat(last.get("status")).isEqualTo("ACTIVE");
    }

    @Test
    @Order(13)
    @DisplayName("Drafting and approving prices are separate permissions, both held by accountants")
    void pricingPermissions() {
        String password = createUserAndActivate(adminToken, "selam.accounts", List.of("ACCOUNTANT"), List.of(BOLE), BOLE);
        String permissions = read(login("selam.accounts", password, null)).get("data").get("user")
                .get("permissions").toString();
        assertThat(permissions).contains("tariff.manage", "billing.approve");

        // Scheduling, added later by migration: doctors call patients from the queue; they do not set up sessions.
        String doctorPassword = createUserAndActivate(adminToken, "abebe.doctor", List.of("DOCTOR"), List.of(BOLE), BOLE);
        String doctor = read(login("abebe.doctor", doctorPassword, null)).get("data").get("user")
                .get("permissions").toString();
        assertThat(doctor).contains("queue.call").doesNotContain("schedule.manage");

        // Laboratory, added later by migration: nurses collect specimens; pathologists keep the catalogue.
        String nursePassword = createUserAndActivate(adminToken, "tigist.nurse", List.of("NURSE"), List.of(BOLE), BOLE);
        String nurse = read(login("tigist.nurse", nursePassword, null)).get("data").get("user")
                .get("permissions").toString();
        assertThat(nurse).contains("lab.collect").doesNotContain("lab.process", "lab.catalogue.manage");
        String pathPassword = createUserAndActivate(adminToken, "lemlem.path", List.of("PATHOLOGIST"), List.of(BOLE), BOLE);
        String pathologist = read(login("lemlem.path", pathPassword, null)).get("data").get("user")
                .get("permissions").toString();
        assertThat(pathologist).contains("lab.collect", "lab.process", "lab.verify", "lab.catalogue.manage");

        // Pharmacy: pharmacists keep the formulary; doctors prescribe from it but do not keep it.
        String pharmPassword = createUserAndActivate(adminToken, "hirut.pharm", List.of("PHARMACIST"), List.of(BOLE), BOLE);
        String pharmacist = read(login("hirut.pharm", pharmPassword, null)).get("data").get("user")
                .get("permissions").toString();
        assertThat(pharmacist).contains("pharmacy.dispense", "stock.manage", "formulary.manage");
        assertThat(doctor).contains("prescription.write").doesNotContain("formulary.manage", "pharmacy.dispense");

        // Radiology: radiographers perform exams but do not report; radiologists do both and keep the catalogue.
        String grapherPassword = createUserAndActivate(adminToken, "hana.grapher", List.of("RADIOGRAPHER"),
                List.of(BOLE), BOLE);
        String grapher = read(login("hana.grapher", grapherPassword, null)).get("data").get("user")
                .get("permissions").toString();
        assertThat(grapher).contains("patient.read", "imaging.perform")
                .doesNotContain("imaging.report", "imaging.catalogue.manage", "order.place");
        String radPassword = createUserAndActivate(adminToken, "meron.rad", List.of("RADIOLOGIST"), List.of(BOLE), BOLE);
        String radiologist = read(login("meron.rad", radPassword, null)).get("data").get("user")
                .get("permissions").toString();
        assertThat(radiologist).contains("imaging.perform", "imaging.report", "imaging.catalogue.manage");
        assertThat(doctor).doesNotContain("imaging.perform", "imaging.report");
    }

    // helpers

    @Test
    @Order(15)
    @DisplayName("MFA is enforced for clinical roles after the grace period; the token can then only enrol")
    void mfaEnforcement() throws Exception {
        String password = createUserAndActivate(adminToken, "nurse.almaz", List.of("NURSE"), List.of(BOLE), BOLE);
        JsonNode inGrace = read(login("nurse.almaz", password, null)).get("data");
        assertThat(inGrace.get("user").get("mfaEnrolmentOnly").asBoolean()).isFalse();
        assertThat(inGrace.get("user").get("mfaEnrolBy").asText()).as("the grace period's end is shown").isNotBlank();
        assertThat(claim(inGrace, "roles")).contains("NURSE");

        String receptionist = createUserAndActivate(adminToken, "rec.hana", List.of("RECEPTIONIST"), List.of(BOLE), BOLE);
        JsonNode notRequired = read(login("rec.hana", receptionist, null)).get("data").get("user");
        assertThat(notRequired.get("mfaEnrolBy").isNull()).as("reception does not need an authenticator").isTrue();

        // The grace period ran out a day ago.
        jdbc.update("UPDATE users SET mfa_required_since = now() - interval '8 days' WHERE username = 'nurse.almaz'");
        JsonNode late = read(login("nurse.almaz", password, null)).get("data");
        assertThat(late.get("user").get("mfaEnrolmentOnly").asBoolean()).isTrue();
        assertThat(claim(late, "roles")).isEmpty();
        assertThat(claim(late, "permissions")).isEmpty();
        String only = late.get("accessToken").asText();
        assertThat(get("/api/v1/auth/sessions", only).getStatusCode())
                .as("anything but enrolment is refused").isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(get("/api/v1/users", only).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(get("/api/v1/auth/me", only).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM outbox_event WHERE payload::text LIKE '%MFA_ENROLMENT_ONLY%'",
                Integer.class)).isPositive();

        // Removing the authenticator later does not restart the grace period: it is kept from the first time.
        Instant since = jdbc.queryForObject("SELECT mfa_required_since FROM users WHERE username = 'nurse.almaz'",
                java.sql.Timestamp.class).toInstant();

        String secret = read(post("/api/v1/auth/mfa/totp", only, Map.of())).get("data").get("secret").asText();
        String code = Totp.codeAt(secret, Totp.stepAt(Instant.now()));
        assertThat(post("/api/v1/auth/mfa/totp/confirm", only, Map.of("code", code)).getStatusCode())
                .isEqualTo(HttpStatus.OK);
        // The code was proved in this session, so its refresh carries full access.
        JsonNode refreshed = read(post("/api/v1/auth/refresh", null,
                Map.of("refreshToken", late.get("refreshToken").asText()))).get("data");
        assertThat(refreshed.get("user").get("mfaEnrolmentOnly").asBoolean()).isFalse();
        assertThat(claim(refreshed, "roles")).contains("NURSE");
        assertThat(claim(refreshed, "amr")).contains("otp");
        assertThat(get("/api/v1/auth/sessions", refreshed.get("accessToken").asText()).getStatusCode())
                .isEqualTo(HttpStatus.OK);
        assertThat(jdbc.queryForObject("SELECT mfa_required_since FROM users WHERE username = 'nurse.almaz'",
                java.sql.Timestamp.class).toInstant()).isEqualTo(since);
    }

    private String createUserAndActivate(String token, String username, List<String> roles,
                                         List<UUID> facilities, UUID primary) {
        ResponseEntity<String> created = post("/api/v1/users", token, user(username, roles, facilities, primary));
        assertThat(created.getStatusCode()).as(created.getBody()).isEqualTo(HttpStatus.CREATED);
        String temporary = read(created).get("data").get("temporaryPassword").asText();
        String chosen = "a chosen pass phrase " + Integer.toHexString(username.hashCode());
        ResponseEntity<String> changed = post("/api/v1/auth/password/expired", null, Map.of("organizationCode", ORG,
                "username", username, "currentPassword", temporary, "newPassword", chosen));
        assertThat(changed.getStatusCode()).as(changed.getBody()).isEqualTo(HttpStatus.OK);
        return chosen;
    }

    private void facility(UUID id, UUID org, String code, String status, Instant at) {
        facilities.apply(new FacilityReference(id, org, null, code, code + " branch", "BRANCH", status,
                "Africa/Addis_Ababa"), at);
    }

    private boolean userExists(String username) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE username = ?", Integer.class, username) > 0;
    }

    private Map<String, Object> facilitiesBody(List<UUID> facilityIds, UUID primary) {
        Map<String, Object> body = new HashMap<>();
        body.put("facilityIds", facilityIds);
        body.put("primaryFacilityId", primary);
        return body;
    }

    /** A claim of the access token, read without checking the signature (the services check it). */
    private List<String> claim(JsonNode tokens, String name) throws Exception {
        String payload = tokens.get("accessToken").asText().split("\\.")[1];
        JsonNode claims = json.readTree(java.util.Base64.getUrlDecoder().decode(payload));
        JsonNode value = claims.get(name);
        if (value == null) {
            return List.of();
        }
        List<String> out = new java.util.ArrayList<>();
        if (value.isArray()) {
            value.forEach(v -> out.add(v.asText()));
        } else {
            out.add(value.asText());
        }
        return out;
    }

    private ResponseEntity<String> put(String path, String token, Object body) {
        return http.exchange(path, HttpMethod.PUT, new HttpEntity<>(body, headers(token)), String.class);
    }

    private Map<String, Object> user(String username, List<String> roles, List<UUID> facilities, UUID primary) {
        Map<String, Object> body = new HashMap<>();
        body.put("username", username);
        body.put("fullName", username.replace('.', ' '));
        body.put("roles", roles);
        body.put("facilityIds", facilities);
        body.put("primaryFacilityId", primary);
        return body;
    }

    private String userIdOf(String username) {
        JsonNode items = read(get("/api/v1/users?term=" + username, adminToken)).get("data").get("items");
        for (JsonNode item : items) {
            if (item.get("username").asText().equals(username)) {
                return item.get("id").asText();
            }
        }
        throw new AssertionError("No user " + username);
    }

    private ResponseEntity<String> login(String username, String password, String totp) {
        Map<String, Object> body = new HashMap<>();
        body.put("organizationCode", ORG);
        body.put("username", username);
        body.put("password", password);
        if (totp != null) {
            body.put("totpCode", totp);
        }
        return post("/api/v1/auth/login", null, body);
    }

    private ResponseEntity<String> post(String path, String token, Object body) {
        return http.exchange(path, HttpMethod.POST, new HttpEntity<>(body, headers(token)), String.class);
    }

    private ResponseEntity<String> get(String path, String token) {
        return http.exchange(path, HttpMethod.GET, new HttpEntity<>(headers(token)), String.class);
    }

    private static HttpHeaders headers(String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (token != null) {
            headers.setBearerAuth(token);
        }
        return headers;
    }

    private JsonNode read(ResponseEntity<String> response) {
        try {
            return json.readTree(response.getBody());
        } catch (Exception e) {
            throw new AssertionError("Not JSON: " + response.getBody(), e);
        }
    }

    private String code(ResponseEntity<String> response) {
        JsonNode error = read(response).path("error");
        return error.path("code").asText(null);
    }

    private String message(ResponseEntity<String> response) {
        return read(response).path("error").path("message").asText(null);
    }
}
