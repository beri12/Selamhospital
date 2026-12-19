package health.selam.hms.patient;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import health.selam.hms.common.outbox.OutboxPublisher;
import health.selam.hms.common.tenant.TenantContext;
import health.selam.hms.patient.dto.PatientResponse;
import health.selam.hms.patient.dto.RegisterPatientRequest;
import health.selam.hms.patient.domain.Sex;
import health.selam.hms.patient.facility.FacilityReference;
import health.selam.hms.patient.facility.FacilityReferences;
import health.selam.hms.patient.service.PatientService;
import health.selam.hms.common.error.ConflictException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.kafka.KafkaContainer;

/**
 * Facility events from the organisation service, as its outbox publisher sends
 * them, arriving at the patient service's consumer through a real broker.
 */
@SpringBootTest
class FacilityEventsIT {

    static final String TOPIC = "selam.facility";
    static final String DEAD_LETTER = "selam.dlq";
    static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");
    static final KafkaContainer kafka = new KafkaContainer("apache/kafka-native:3.8.0");

    static {
        postgres.start();
        kafka.start();
        try (AdminClient admin = AdminClient.create(Map.of("bootstrap.servers", kafka.getBootstrapServers()))) {
            admin.createTopics(List.of(new NewTopic(TOPIC, 3, (short) 1)
                            .configs(Map.of("cleanup.policy", "compact")),
                    new NewTopic(DEAD_LETTER, 1, (short) 1))).all().get();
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
        registry.add("selam.events.retry-max-interval-ms", () -> "1000");
    }

    @Autowired
    KafkaTemplate<String, String> producer;

    @Autowired
    FacilityReferences references;

    @Autowired
    PatientService patients;

    @Autowired
    ObjectMapper json;

    final UUID org = UUID.randomUUID();
    final UUID bole = UUID.randomUUID();

    @AfterEach
    void signOut() {
        TenantContext.clear();
    }

    @Test
    @DisplayName("A registered facility numbers MRNs with its code; once closed, it registers no one")
    void facilityLifecycle() throws Exception {
        Instant t0 = Instant.parse("2026-12-19T08:00:00Z");
        send("FacilityRegistered", 1, t0, Map.of("facilityId", bole, "organizationId", org, "code", "BOLE",
                "name", "Selam Bole Hospital", "type", "HOSPITAL", "timeZone", "Africa/Addis_Ababa"));
        await(() -> references.find(org, bole).isPresent(), "the facility arrives");
        assertThat(references.find(org, bole).get().code()).isEqualTo("BOLE");

        PatientResponse first = register();
        assertThat(mrn(first)).isEqualTo("BOLE-000001");
        assertThat(mrn(register())).isEqualTo("BOLE-000002");

        // Closed: a full-state FacilityChanged. Then an older event arrives late and is ignored.
        send("FacilityChanged", 2, t0.plusSeconds(60), changed("Selam Bole Hospital", "INACTIVE"));
        await(() -> !references.find(org, bole).get().active(), "the closure arrives");
        send("FacilityChanged", 2, t0.plusSeconds(30), changed("Selam Bole (old name)", "ACTIVE"));
        send("FacilityTimeZoneNoted", 1, t0.plusSeconds(90), Map.of("facilityId", bole)); // not used here; skipped
        UUID marker = UUID.randomUUID();
        send("FacilityRegistered", 1, t0, Map.of("facilityId", marker, "organizationId", org, "code", "MARK",
                "name", "Marker", "type", "CLINIC", "timeZone", "Africa/Addis_Ababa"));
        await(() -> references.find(org, marker).isPresent(), "the events behind the stale one are processed");
        FacilityReference now = references.find(org, bole).get();
        assertThat(now.status()).isEqualTo("INACTIVE");
        assertThat(now.name()).isEqualTo("Selam Bole Hospital");

        try {
            register();
            throw new AssertionError("registered at a closed facility");
        } catch (ConflictException e) {
            assertThat(e.getCode()).isEqualTo("FACILITY_INACTIVE");
        }
    }

    @Test
    @DisplayName("Unreadable facility events go to the dead letter topic and the rest carry on")
    void unreadableEventsAreRefused() throws Exception {
        String key = UUID.randomUUID().toString();
        Instant t = Instant.now();
        // FacilityChanged version 1 never carried the code.
        sendRaw(key, "FacilityChanged", "1", t, json.writeValueAsString(Map.of("facilityId", bole,
                "organizationId", org, "name", "x", "status", "ACTIVE", "timeZone", "Africa/Addis_Ababa")));
        sendRaw(key, null, "1", t, "{}");                                  // no type header
        sendRaw(key, "FacilityRegistered", "1", t, "not json");
        sendRaw(key, "FacilityRegistered", "1", t, json.writeValueAsString(Map.of("facilityId", bole,
                "organizationId", org, "name", "No code", "type", "HOSPITAL")));

        UUID after = UUID.randomUUID();
        sendRaw(key, "FacilityRegistered", "1", t, json.writeValueAsString(Map.of("facilityId", after,
                "organizationId", org, "code", "AFTER", "name", "After", "type", "CLINIC", "timeZone", "UTC")));
        await(() -> references.find(org, after).isPresent(), "the good event behind the bad ones");
        assertThat(references.find(org, bole)).isEmpty();
        assertThat(deadLetters(key, 4)).hasSize(4);
    }

    // ---------------------------------------------------------------------------------------------

    Map<String, Object> changed(String name, String status) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("facilityId", bole);
        m.put("organizationId", org);
        m.put("parentId", null);
        m.put("code", "BOLE");
        m.put("name", name);
        m.put("type", "HOSPITAL");
        m.put("status", status);
        m.put("timeZone", "Africa/Addis_Ababa");
        return m;
    }

    PatientResponse register() {
        TenantContext.set(new TenantContext.Principal(UUID.randomUUID(), org, bole, Set.of(bole),
                Set.of("RECEPTIONIST"), false));
        return patients.register(new RegisterPatientRequest("Selam", null, "Test" + System.nanoTime(),
                LocalDate.of(1990, 1, 1), false, Sex.FEMALE, null, null, null, "am", bole, true, false), true);
    }

    static String mrn(PatientResponse p) {
        return p.identifiers().stream().filter(i -> i.type().equals("MRN")).findFirst().orElseThrow().value();
    }

    /** As the organisation service's outbox publisher sends it: keyed by facility, with the event headers. */
    void send(String type, int version, Instant at, Map<String, Object> payload) throws Exception {
        sendRaw(String.valueOf(payload.get("facilityId")), type, Integer.toString(version), at,
                json.writeValueAsString(payload));
    }

    void sendRaw(String key, String type, String version, Instant at, String value) throws Exception {
        ProducerRecord<String, String> r = new ProducerRecord<>(TOPIC, key, value);
        r.headers().add(OutboxPublisher.EVENT_ID, UUID.randomUUID().toString().getBytes(StandardCharsets.UTF_8));
        if (type != null) {
            r.headers().add(OutboxPublisher.EVENT_TYPE, type.getBytes(StandardCharsets.UTF_8));
        }
        r.headers().add(OutboxPublisher.EVENT_VERSION, version.getBytes(StandardCharsets.UTF_8));
        r.headers().add(OutboxPublisher.ORGANIZATION_ID, org.toString().getBytes(StandardCharsets.UTF_8));
        r.headers().add(OutboxPublisher.OCCURRED_AT, at.toString().getBytes(StandardCharsets.UTF_8));
        producer.send(r).get();
    }

    static void await(Supplier<Boolean> condition, String what) throws InterruptedException {
        Instant deadline = Instant.now().plus(Duration.ofSeconds(45));
        while (Instant.now().isBefore(deadline)) {
            if (Boolean.TRUE.equals(condition.get())) {
                return;
            }
            Thread.sleep(200);
        }
        throw new AssertionError("Timed out waiting until " + what);
    }

    static List<ConsumerRecord<String, String>> deadLetters(String key, int expected) {
        Properties p = new Properties();
        p.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers());
        p.put(ConsumerConfig.GROUP_ID_CONFIG, "dead-letter-reader-" + UUID.randomUUID());
        p.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        p.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        p.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        List<ConsumerRecord<String, String>> found = new ArrayList<>();
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(p)) {
            consumer.subscribe(List.of(DEAD_LETTER));
            Instant deadline = Instant.now().plus(Duration.ofSeconds(45));
            while (found.size() < expected && Instant.now().isBefore(deadline)) {
                consumer.poll(Duration.ofMillis(500)).forEach(r -> {
                    if (key.equals(r.key())) {
                        found.add(r);
                    }
                });
            }
        }
        return found;
    }

    static Optional<Void> none() {
        return Optional.empty();
    }
}
