package health.selam.hms.appointment;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import health.selam.hms.appointment.reference.References;
import health.selam.hms.common.facility.FacilityReferences;
import health.selam.hms.common.outbox.OutboxPublisher;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.function.Supplier;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringDeserializer;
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
 * Facility, department and staff events, as the organisation and identity
 * outbox publishers send them, through a real broker into the appointment
 * service's copies.
 */
@SpringBootTest
class ReferenceEventsIT {

    static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");
    static final KafkaContainer kafka = new KafkaContainer("apache/kafka-native:3.8.0");

    static {
        postgres.start();
        kafka.start();
        try (AdminClient admin = AdminClient.create(Map.of("bootstrap.servers", kafka.getBootstrapServers()))) {
            Map<String, String> compact = Map.of("cleanup.policy", "compact");
            admin.createTopics(List.of(new NewTopic("selam.facility", 3, (short) 1).configs(compact),
                    new NewTopic("selam.department", 3, (short) 1).configs(compact),
                    new NewTopic("selam.staff", 3, (short) 1).configs(compact),
                    new NewTopic("selam.triage", 3, (short) 1),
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
        registry.add("selam.events.retry-max-interval-ms", () -> "1000");
    }

    @Autowired KafkaTemplate<String, String> producer;
    @Autowired FacilityReferences facilities;
    @Autowired References references;
    @Autowired ObjectMapper json;
    @Autowired health.selam.hms.appointment.queue.QueueStore queues;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;

    final UUID org = UUID.randomUUID();
    final UUID bole = UUID.randomUUID();
    final UUID opd = UUID.randomUUID();
    final UUID doctor = UUID.randomUUID();

    @Test
    @DisplayName("Facility time zone, clinics and doctors arrive; later states win and older ones are ignored")
    void referencesArrive() throws Exception {
        Instant t0 = Instant.parse("2026-12-19T08:00:00Z");
        send("selam.facility", bole, "FacilityRegistered", 1, t0, Map.of("facilityId", bole, "organizationId", org,
                "code", "BOLE", "name", "Selam Bole", "type", "HOSPITAL", "timeZone", "Africa/Addis_Ababa"));
        send("selam.department", opd, "DepartmentChanged", 1, t0, department("ACTIVE"));
        send("selam.staff", doctor, "StaffChanged", 1, t0, staff("PENDING", List.of(bole)));

        await(() -> facilities.find(org, bole).isPresent() && references.department(org, opd).isPresent()
                && references.staff(org, doctor).isPresent(), "all three arrive");
        assertThat(facilities.find(org, bole).get().timeZone()).isEqualTo("Africa/Addis_Ababa");
        assertThat(references.clinics(org, bole)).extracting(d -> d.code()).containsExactly("OPD");
        assertThat(references.doctorsAt(org, bole)).extracting(s -> s.fullName()).containsExactly("Abebe Kebede");

        send("selam.staff", doctor, "StaffChanged", 1, t0.plusSeconds(60), staff("SUSPENDED", List.of(bole)));
        send("selam.staff", doctor, "StaffChanged", 1, t0.plusSeconds(30), staff("ACTIVE", List.of(bole)));
        send("selam.department", opd, "DepartmentChanged", 1, t0.plusSeconds(60), department("INACTIVE"));
        await(() -> references.department(org, opd).map(d -> !d.active()).orElse(false), "the clinic closes");
        await(() -> "SUSPENDED".equals(references.staff(org, doctor).get().status()), "the suspension");
        assertThat(references.doctorsAt(org, bole)).isEmpty();
        assertThat(references.clinics(org, bole)).isEmpty();
    }

    @Test
    @DisplayName("A staff event that cannot be read goes to the dead letter topic; the next one is still applied")
    void unreadable() throws Exception {
        UUID bad = UUID.randomUUID();
        Map<String, Object> noRoles = new LinkedHashMap<>(staff("ACTIVE", List.of(bole)));
        noRoles.put("userId", bad);
        noRoles.remove("roles");
        send("selam.staff", bad, "StaffChanged", 1, Instant.now(), noRoles);
        UUID good = UUID.randomUUID();
        Map<String, Object> fine = new LinkedHashMap<>(staff("ACTIVE", List.of(bole)));
        fine.put("userId", good);
        send("selam.staff", bad, "StaffChanged", 1, Instant.now(), fine); // same key, so same partition, after it

        await(() -> references.staff(org, good).isPresent(), "the good event behind the bad one");
        assertThat(references.staff(org, bad)).isEmpty();
        Properties p = new Properties();
        p.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers());
        p.put(ConsumerConfig.GROUP_ID_CONFIG, "dlq-reader-" + UUID.randomUUID());
        p.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        try (KafkaConsumer<String, String> dlq = new KafkaConsumer<>(p, new StringDeserializer(), new StringDeserializer())) {
            dlq.subscribe(List.of("selam.dlq"));
            Instant deadline = Instant.now().plusSeconds(30);
            boolean found = false;
            while (!found && Instant.now().isBefore(deadline)) {
                for (var r : dlq.poll(Duration.ofMillis(500))) {
                    found |= bad.toString().equals(r.key()) && r.value().contains("Abebe");
                }
            }
            assertThat(found).as("the refused event is in selam.dlq").isTrue();
        }
    }

    @Test
    @DisplayName("TriageRecorded from the clinical service moves the ticket; an unreadable one does not block the next")
    void triageMovesTheQueue() throws Exception {
        String zone = "Africa/Addis_Ababa";
        facilities.apply(new health.selam.hms.common.facility.FacilityReference(bole, org, null, "BOLE", "Bole",
                "HOSPITAL", "ACTIVE", zone), Instant.parse("2026-12-01T00:00:00Z"));
        Instant now = Instant.now();
        UUID queue = queues.queue(org, bole, opd, now.atZone(java.time.ZoneId.of(zone)).toLocalDate(), "OPD");
        UUID ticket = UUID.randomUUID();
        UUID patient = UUID.randomUUID();
        queues.insert(ticket, queue, org, patient, null, "OPD-001", UUID.randomUUID(), now);

        send("selam.triage", patient, "TriageRecorded", 1, now, triage(patient, ticket, "PURPLE", now));
        send("selam.triage", patient, "TriageRecorded", 1, now, triage(patient, ticket, "ORANGE", now));
        await(() -> "ORANGE".equals(jdbc.queryForObject("SELECT triage_level FROM queue_tickets WHERE id = ?",
                String.class, ticket)), "the ticket to take the nurse's level");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM outbox_event WHERE event_type = 'QueueTicketTriaged' "
                + "AND aggregate_id = ?", Integer.class, ticket)).isEqualTo(1);
    }

    Map<String, Object> triage(UUID patient, UUID ticket, String level, Instant at) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("assessmentId", UUID.randomUUID());
        m.put("organizationId", org);
        m.put("facilityId", bole);
        m.put("patientId", patient);
        m.put("ticketId", ticket);
        m.put("appointmentId", null);
        m.put("level", level);
        m.put("assessedAt", at.toString());
        return m;
    }

    Map<String, Object> department(String status) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("departmentId", opd);
        m.put("organizationId", org);
        m.put("facilityId", bole);
        m.put("code", "OPD");
        m.put("name", "Outpatients");
        m.put("type", "CLINICAL");
        m.put("status", status);
        return m;
    }

    Map<String, Object> staff(String status, List<UUID> where) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("userId", doctor);
        m.put("organizationId", org);
        m.put("fullName", "Abebe Kebede");
        m.put("roles", List.of("DOCTOR"));
        m.put("facilityIds", where);
        m.put("status", status);
        return m;
    }

    void send(String topic, UUID key, String type, int version, Instant at, Map<String, Object> payload)
            throws Exception {
        ProducerRecord<String, String> r = new ProducerRecord<>(topic, key.toString(), json.writeValueAsString(payload));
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
