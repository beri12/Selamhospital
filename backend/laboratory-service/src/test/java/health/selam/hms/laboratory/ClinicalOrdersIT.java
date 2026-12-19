package health.selam.hms.laboratory;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import health.selam.hms.common.outbox.OutboxPublisher;
import health.selam.hms.laboratory.catalogue.CatalogueDtos.AnalyteRequest;
import health.selam.hms.laboratory.catalogue.CatalogueDtos.TestRequest;
import health.selam.hms.laboratory.catalogue.CatalogueStore;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.kafka.KafkaContainer;

/** OrderPlaced events from the clinical service, through a real broker, become laboratory orders. */
@SpringBootTest
class ClinicalOrdersIT {

    static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");
    static final KafkaContainer kafka = new KafkaContainer("apache/kafka-native:3.8.0");

    static {
        postgres.start();
        kafka.start();
        try (AdminClient admin = AdminClient.create(Map.of("bootstrap.servers", kafka.getBootstrapServers()))) {
            admin.createTopics(List.of(new NewTopic("selam.facility", 3, (short) 1)
                            .configs(Map.of("cleanup.policy", "compact")),
                    new NewTopic("selam.clinical", 3, (short) 1),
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
    @Autowired CatalogueStore catalogue;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;

    final UUID org = UUID.randomUUID();
    final UUID bole = UUID.randomUUID();

    @Test
    @DisplayName("A laboratory OrderPlaced makes an order; other orders are skipped; an old version goes to the DLQ")
    void ordersArrive() throws Exception {
        catalogue.insert(UUID.randomUUID(), org, new TestRequest("HB", "Haemoglobin", "EDTA whole blood", "Haematology",
                60, true, List.of(new AnalyteRequest("HGB", "Haemoglobin", "NUMERIC", "g/dL", 1, List.of())), null),
                UUID.randomUUID(), Instant.now());
        UUID encounter = UUID.randomUUID();
        UUID imaging = UUID.randomUUID();
        UUID old = UUID.randomUUID();
        UUID lab = UUID.randomUUID();
        send(encounter, 2, placed(imaging, encounter, "IMAGING", "CXR"));
        Map<String, Object> v1 = placed(old, encounter, "LABORATORY", "HB");
        v1.remove("orderedBy");
        send(encounter, 1, v1);
        send(encounter, 2, placed(lab, encounter, "LABORATORY", "HB"));
        send(encounter, 2, placed(lab, encounter, "LABORATORY", "HB")); // delivered twice

        await(() -> count(lab) == 1, "the laboratory order");
        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM lab_orders WHERE clinical_order_id = ?", lab);
        assertThat(row.get("status")).isEqualTo("AWAITING_COLLECTION");
        assertThat(row.get("priority")).isEqualTo("STAT");
        assertThat(row.get("panel_name")).isEqualTo("Haemoglobin");
        assertThat(row.get("ordering_clinician_name")).isEqualTo("Abebe Kebede");
        assertThat(count(imaging)).isZero();
        assertThat(count(old)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM lab_orders WHERE encounter_id = ?", Integer.class,
                encounter)).isEqualTo(1);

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
                    found |= r.value().contains(old.toString());
                }
            }
            assertThat(found).as("the version 1 laboratory order is in selam.dlq").isTrue();
        }
    }

    Map<String, Object> placed(UUID order, UUID encounter, String type, String code) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("orderId", order.toString());
        e.put("encounterId", encounter.toString());
        e.put("organizationId", org.toString());
        e.put("facilityId", bole.toString());
        e.put("patientId", UUID.randomUUID().toString());
        e.put("orderType", type);
        e.put("itemCode", code);
        e.put("priority", "STAT");
        e.put("orderedBy", UUID.randomUUID().toString());
        e.put("orderedByName", "Abebe Kebede");
        e.put("orderedAt", "2027-01-04T05:10:00Z");
        return e;
    }

    int count(UUID clinicalOrder) {
        return jdbc.queryForObject("SELECT count(*) FROM lab_orders WHERE clinical_order_id = ?", Integer.class,
                clinicalOrder);
    }

    void send(UUID key, int version, Map<String, Object> payload) throws Exception {
        ProducerRecord<String, String> r = new ProducerRecord<>("selam.clinical", key.toString(),
                json.writeValueAsString(payload));
        r.headers().add(OutboxPublisher.EVENT_ID, UUID.randomUUID().toString().getBytes(StandardCharsets.UTF_8));
        r.headers().add(OutboxPublisher.EVENT_TYPE, "OrderPlaced".getBytes(StandardCharsets.UTF_8));
        r.headers().add(OutboxPublisher.EVENT_VERSION, Integer.toString(version).getBytes(StandardCharsets.UTF_8));
        r.headers().add(OutboxPublisher.OCCURRED_AT, Instant.now().toString().getBytes(StandardCharsets.UTF_8));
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
