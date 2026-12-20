package health.selam.hms.pharmacy;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import health.selam.hms.common.outbox.OutboxPublisher;
import health.selam.hms.pharmacy.formulary.FormularyDtos.MedicineRequest;
import health.selam.hms.pharmacy.formulary.FormularyStore;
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

/** OrderPlaced events from the clinical service, through a real broker, become prescription items. */
@SpringBootTest
class PrescriptionsIT {

    static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");
    static final KafkaContainer kafka = new KafkaContainer("apache/kafka-native:3.8.0");

    static {
        postgres.start();
        kafka.start();
        try (AdminClient admin = AdminClient.create(Map.of("bootstrap.servers", kafka.getBootstrapServers()))) {
            admin.createTopics(List.of(new NewTopic("selam.facility", 3, (short) 1)
                            .configs(Map.of("cleanup.policy", "compact")),
                    new NewTopic("selam.clinical", 3, (short) 1),
                    new NewTopic("selam.billing", 3, (short) 1),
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
    @Autowired FormularyStore formulary;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;

    final UUID org = UUID.randomUUID();
    final UUID bole = UUID.randomUUID();

    @Test
    @DisplayName("A medication OrderPlaced files a prescription item; other orders are skipped; bad ones go to the DLQ")
    void prescriptionsArrive() throws Exception {
        formulary.insert(UUID.randomUUID(), org, new MedicineRequest("AMOX500", "Amoxicillin", null, "500 mg",
                "CAPSULE", "CAPSULE", "PENICILLIN", false, true, null), UUID.randomUUID(), Instant.now());
        UUID encounter = UUID.randomUUID();
        UUID lab = UUID.randomUUID();
        UUID old = UUID.randomUUID();
        UUID broken = UUID.randomUUID();
        UUID med = UUID.randomUUID();
        send(encounter, 2, placed(lab, encounter, "LABORATORY", "HB"));
        send(encounter, 1, placed(old, encounter, "MEDICATION", "AMOX500"));
        Map<String, Object> noQuantity = placed(broken, encounter, "MEDICATION", "AMOX500");
        noQuantity.put("quantity", "a few");
        send(encounter, 2, noQuantity);
        send(encounter, 2, placed(med, encounter, "MEDICATION", "AMOX500"));
        send(encounter, 2, placed(med, encounter, "MEDICATION", "AMOX500")); // delivered twice

        await(() -> count(med) == 1, "the prescription item");
        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM prescription_items WHERE clinical_order_id = ?", med);
        assertThat(row.get("status")).isEqualTo("PENDING");
        assertThat(row.get("medicine_name")).isEqualTo("Amoxicillin 500 mg capsule");
        assertThat(row.get("dose")).isEqualTo("500 mg");
        assertThat(row.get("frequency")).isEqualTo("Three times a day");
        assertThat(row.get("duration_days")).isEqualTo(7);
        assertThat(row.get("priority")).isEqualTo("STAT");
        assertThat(new java.math.BigDecimal(row.get("quantity").toString())).isEqualByComparingTo("21");
        Map<String, Object> rx = jdbc.queryForMap("SELECT * FROM prescriptions WHERE encounter_id = ?", encounter);
        assertThat(rx.get("prescriber_name")).isEqualTo("Abebe Kebede");
        assertThat(rx.get("status")).isEqualTo("NEW");
        assertThat(count(lab)).isZero();
        assertThat(count(old)).isZero();
        assertThat(count(broken)).isZero();

        // Billing's word that the invoice holding it is paid releases it for dispensing.
        UUID item = (UUID) row.get("id");
        assertThat(row.get("payment_basis")).isNull();
        Map<String, Object> cleared = new LinkedHashMap<>();
        cleared.put("invoiceId", UUID.randomUUID().toString());
        cleared.put("invoiceNumber", "BOLE-INV-2027-000009");
        cleared.put("organizationId", org.toString());
        cleared.put("facilityId", bole.toString());
        cleared.put("patientId", UUID.randomUUID().toString());
        cleared.put("basis", "PAID");
        cleared.put("reason", null);
        cleared.put("clearedByName", "Tigist Alemu");
        cleared.put("clearedAt", "2027-01-04T06:00:00Z");
        cleared.put("charges", List.of(Map.of("sourceType", "CLINICAL_ORDER", "sourceId", UUID.randomUUID().toString()),
                Map.of("sourceType", "PRESCRIPTION_ITEM", "sourceId", item.toString())));
        send("selam.billing", "ChargesCleared", encounter, 1, cleared);
        await(() -> "PAID".equals(jdbc.queryForObject("SELECT payment_basis FROM prescription_items WHERE id = ?",
                String.class, item)), "the item cleared by payment");
        assertThat(jdbc.queryForObject("SELECT payment_invoice_number FROM prescription_items WHERE id = ?",
                String.class, item)).isEqualTo("BOLE-INV-2027-000009");

        Properties p = new Properties();
        p.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers());
        p.put(ConsumerConfig.GROUP_ID_CONFIG, "dlq-reader-" + UUID.randomUUID());
        p.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        try (KafkaConsumer<String, String> dlq = new KafkaConsumer<>(p, new StringDeserializer(), new StringDeserializer())) {
            dlq.subscribe(List.of("selam.dlq"));
            Instant deadline = Instant.now().plusSeconds(30);
            boolean foundOld = false;
            boolean foundBroken = false;
            while (!(foundOld && foundBroken) && Instant.now().isBefore(deadline)) {
                for (var r : dlq.poll(Duration.ofMillis(500))) {
                    foundOld |= r.value().contains(old.toString());
                    foundBroken |= r.value().contains(broken.toString());
                }
            }
            assertThat(foundOld).as("the version 1 medication order is in selam.dlq").isTrue();
            assertThat(foundBroken).as("the unreadable quantity is in selam.dlq").isTrue();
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
        e.put("itemName", "Amoxicillin 500 mg capsule");
        e.put("priority", "STAT");
        e.put("orderedBy", UUID.randomUUID().toString());
        e.put("orderedByName", "Abebe Kebede");
        e.put("orderedAt", "2027-01-04T05:10:00Z");
        e.put("dose", "500 mg");
        e.put("route", "ORAL");
        e.put("frequency", "Three times a day");
        e.put("durationDays", "7");
        e.put("quantity", "21");
        return e;
    }

    int count(UUID clinicalOrder) {
        return jdbc.queryForObject("SELECT count(*) FROM prescription_items WHERE clinical_order_id = ?", Integer.class,
                clinicalOrder);
    }

    void send(UUID key, int version, Map<String, Object> payload) throws Exception {
        send("selam.clinical", "OrderPlaced", key, version, payload);
    }

    void send(String topic, String type, UUID key, int version, Map<String, Object> payload) throws Exception {
        ProducerRecord<String, String> r = new ProducerRecord<>(topic, key.toString(),
                json.writeValueAsString(payload));
        r.headers().add(OutboxPublisher.EVENT_ID, UUID.randomUUID().toString().getBytes(StandardCharsets.UTF_8));
        r.headers().add(OutboxPublisher.EVENT_TYPE, type.getBytes(StandardCharsets.UTF_8));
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
