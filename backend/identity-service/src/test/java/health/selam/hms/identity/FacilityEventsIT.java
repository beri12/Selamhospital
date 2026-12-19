package health.selam.hms.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import health.selam.hms.common.error.ConflictException;
import health.selam.hms.common.facility.FacilityReferences;
import health.selam.hms.common.outbox.OutboxPublisher;
import health.selam.hms.common.tenant.TenantContext;
import health.selam.hms.identity.api.dto.UserDtos;
import health.selam.hms.identity.repository.IdentityRepositories.UserRepository;
import health.selam.hms.identity.service.FacilityAccess;
import health.selam.hms.identity.service.UserAdministrationService;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.kafka.KafkaContainer;

/**
 * Identity's copy of the facilities, filled from the organisation service's
 * events through a real broker, deciding what an administrator may assign and
 * what a token carries. The consumer itself is shared code; the patient
 * service's FacilityEventsIT covers its handling of bad and late events.
 */
@SpringBootTest
class FacilityEventsIT {

    static final String TOPIC = "selam.facility";
    static final String ORG = "EVENTS-GH";
    static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");
    static final KafkaContainer kafka = new KafkaContainer("apache/kafka-native:3.8.0");

    static {
        postgres.start();
        kafka.start();
        try (AdminClient admin = AdminClient.create(Map.of("bootstrap.servers", kafka.getBootstrapServers()))) {
            admin.createTopics(List.of(new NewTopic(TOPIC, 3, (short) 1).configs(Map.of("cleanup.policy", "compact")),
                    new NewTopic("selam.dlq", 1, (short) 1))).all().get();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.kafka.bootstrap-servers", kafka::getBootstrapServers);
        registry.add("selam.identity.keys.allow-ephemeral", () -> "true");
        registry.add("selam.identity.bootstrap.organization-code", () -> ORG);
        registry.add("selam.identity.bootstrap.organization-name", () -> "Events Test Hospital Group");
        registry.add("selam.identity.bootstrap.admin-username", () -> "events.admin");
        registry.add("selam.identity.bootstrap.admin-password", () -> "an initial secret for events");
    }

    @Autowired
    KafkaTemplate<String, String> producer;

    @Autowired
    FacilityReferences references;

    @Autowired
    FacilityAccess access;

    @Autowired
    UserAdministrationService administration;

    @Autowired
    UserRepository users;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ObjectMapper json;

    @AfterEach
    void signOut() {
        TenantContext.clear();
    }

    @Test
    @DisplayName("A facility can be assigned once its event arrives, and leaves the user's access when it closes")
    void facilityLifecycle() throws Exception {
        UUID org = jdbc.queryForObject("SELECT id FROM organizations_ref WHERE code = ?", UUID.class, ORG);
        UUID bole = UUID.randomUUID();
        TenantContext.set(new TenantContext.Principal(UUID.randomUUID(), org, null, Set.of(),
                Set.of("ORG_ADMIN"), false));

        assertThatThrownBy(() -> create("before.event", bole))
                .isInstanceOfSatisfying(ConflictException.class,
                        e -> assertThat(e.getCode()).isEqualTo("FACILITY_NOT_KNOWN"));

        Instant t0 = Instant.parse("2026-12-19T08:00:00Z");
        send("FacilityRegistered", 1, t0, state(bole, org, "ACTIVE"));
        await(() -> references.find(org, bole).isPresent(), "the facility arrives");

        UUID userId = create("after.event", bole).user().id();
        assertThat(access.workable(users.findById(userId).orElseThrow())).containsExactly(bole);

        send("FacilityChanged", 2, t0.plusSeconds(60), state(bole, org, "INACTIVE"));
        await(() -> !references.find(org, bole).get().active(), "the closure arrives");
        assertThat(access.workable(users.findById(userId).orElseThrow())).isEmpty();
        assertThatThrownBy(() -> create("after.closure", bole))
                .isInstanceOfSatisfying(ConflictException.class,
                        e -> assertThat(e.getCode()).isEqualTo("FACILITY_INACTIVE"));
    }

    UserDtos.CreatedUserResponse create(String username, UUID facility) {
        return administration.create(new UserDtos.CreateUserRequest(username, username, null, null,
                Set.of("NURSE"), Set.of(facility), facility));
    }

    static Map<String, Object> state(UUID facility, UUID org, String status) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("facilityId", facility);
        m.put("organizationId", org);
        m.put("parentId", null);
        m.put("code", "BOLE");
        m.put("name", "Selam Bole Hospital");
        m.put("type", "HOSPITAL");
        m.put("status", status);
        m.put("timeZone", "Africa/Addis_Ababa");
        return m;
    }

    /** As the organisation service's outbox publisher sends it: keyed by facility, with the event headers. */
    void send(String type, int version, Instant at, Map<String, Object> payload) throws Exception {
        ProducerRecord<String, String> r = new ProducerRecord<>(TOPIC, String.valueOf(payload.get("facilityId")),
                json.writeValueAsString(payload));
        r.headers().add(OutboxPublisher.EVENT_ID, UUID.randomUUID().toString().getBytes(StandardCharsets.UTF_8));
        r.headers().add(OutboxPublisher.EVENT_TYPE, type.getBytes(StandardCharsets.UTF_8));
        r.headers().add(OutboxPublisher.EVENT_VERSION, Integer.toString(version).getBytes(StandardCharsets.UTF_8));
        r.headers().add(OutboxPublisher.OCCURRED_AT, at.toString().getBytes(StandardCharsets.UTF_8));
        producer.send(r).get();
    }

    static void await(Supplier<Boolean> condition, String what) throws InterruptedException {
        Instant deadline = Instant.now().plus(Duration.ofSeconds(45));
        while (Instant.now().isBefore(deadline)) {
            if (condition.get()) {
                return;
            }
            Thread.sleep(200);
        }
        throw new AssertionError("Timed out waiting: " + what);
    }
}
