package health.selam.hms.billing;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import health.selam.hms.common.facility.FacilityReference;
import health.selam.hms.common.facility.FacilityReferences;
import health.selam.hms.common.outbox.OutboxPublisher;
import java.math.BigDecimal;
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

/**
 * Through a real broker: approved tariffs from the organisation service, and
 * charges from laboratory orders and dispensed medicines.
 */
@SpringBootTest
class ChargesIT {

    static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");
    static final KafkaContainer kafka = new KafkaContainer("apache/kafka-native:3.8.0");

    static {
        postgres.start();
        kafka.start();
        try (AdminClient admin = AdminClient.create(Map.of("bootstrap.servers", kafka.getBootstrapServers()))) {
            admin.createTopics(List.of(new NewTopic("selam.facility", 3, (short) 1)
                            .configs(Map.of("cleanup.policy", "compact")),
                    new NewTopic("selam.tariff", 3, (short) 1),
                    new NewTopic("selam.clinical", 3, (short) 1),
                    new NewTopic("selam.pharmacy", 3, (short) 1),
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
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;

    final UUID org = UUID.randomUUID();
    final UUID bole = UUID.randomUUID();

    @Test
    @DisplayName("Tariffs are kept and closed; lab orders and verified medicines are billed once, a rejected one withdrawn; bad events go to the DLQ")
    void tariffsAndCharges() throws Exception {
        facilities.apply(new FacilityReference(bole, org, null, "BOLE", "Selam Bole", "HOSPITAL", "ACTIVE",
                "Africa/Addis_Ababa"), Instant.parse("2026-12-01T00:00:00Z"));
        UUID oldCbc = UUID.randomUUID();
        UUID cbc = UUID.randomUUID();
        UUID amox = UUID.randomUUID();
        UUID badTariff = UUID.randomUUID();
        send("selam.tariff", oldCbc, "TariffApproved", 1, tariff(oldCbc, "CBC", "Complete blood count", "120", "2026-01-01"));
        send("selam.tariff", oldCbc, "TariffClosed", 1, Map.of("tariffId", oldCbc.toString(),
                "organizationId", org.toString(), "replacedBy", cbc.toString(), "effectiveTo", "2026-12-31"));
        send("selam.tariff", cbc, "TariffApproved", 1, tariff(cbc, "CBC", "Complete blood count", "150.00", "2027-01-01"));
        // Written before serviceName was added: still read.
        Map<String, Object> unnamed = tariff(amox, "AMOX500", null, "12.5", "2026-06-01");
        unnamed.remove("serviceName");
        send("selam.tariff", amox, "TariffApproved", 1, unnamed);
        Map<String, Object> negative = tariff(badTariff, "XRAY", "Chest X-ray", "-5", "2026-06-01");
        send("selam.tariff", badTariff, "TariffApproved", 1, negative);

        await(() -> count("SELECT count(*) FROM tariff_reference WHERE organization_id = '" + org + "'") == 3,
                "three tariffs");
        await(() -> count("SELECT count(*) FROM tariff_reference WHERE tariff_id = '" + oldCbc
                + "' AND effective_to = DATE '2026-12-31'") == 1, "the old price closed");

        UUID patient = UUID.randomUUID();
        UUID encounter = UUID.randomUUID();
        UUID labOrder = UUID.randomUUID();
        UUID medOrder = UUID.randomUUID();
        UUID oldLab = UUID.randomUUID();
        send("selam.clinical", encounter, "OrderPlaced", 2, placed(labOrder, encounter, patient, "LABORATORY", "CBC"));
        send("selam.clinical", encounter, "OrderPlaced", 2, placed(labOrder, encounter, patient, "LABORATORY", "CBC"));
        send("selam.clinical", encounter, "OrderPlaced", 2, placed(medOrder, encounter, patient, "MEDICATION", "AMOX500"));
        send("selam.clinical", encounter, "OrderPlaced", 1, placed(oldLab, encounter, patient, "LABORATORY", "CBC"));

        UUID item = UUID.randomUUID();
        Map<String, Object> verified = verified(encounter, patient, item, "21");
        send("selam.pharmacy", encounter, "MedicationVerified", 1, verified);
        send("selam.pharmacy", encounter, "MedicationVerified", 1, verified); // delivered twice
        UUID brokenItem = UUID.randomUUID();
        send("selam.pharmacy", encounter, "MedicationVerified", 1, verified(encounter, patient, brokenItem, "twenty"));
        // Giving it out no longer charges: it was charged when verified.
        send("selam.pharmacy", encounter, "MedicationDispensed", 1, Map.of("dispensingId", UUID.randomUUID().toString(),
                "organizationId", org.toString(), "lines", List.of()));
        // A verified item the pharmacist then rejects: charged, then withdrawn from the open invoice.
        UUID rejected = UUID.randomUUID();
        send("selam.pharmacy", encounter, "MedicationVerified", 1, verified(encounter, patient, rejected, "6"));
        await(() -> count("SELECT count(*) FROM invoice_lines WHERE source_id = '" + rejected + "'") == 1,
                "the second medicine charged");
        send("selam.pharmacy", encounter, "PrescriptionItemRejected", 1, Map.of("prescriptionItemId",
                rejected.toString(), "organizationId", org.toString(), "facilityId", bole.toString()));
        await(() -> count("SELECT count(*) FROM invoice_lines WHERE source_id = '" + rejected + "'") == 0,
                "the rejected medicine's charge withdrawn");

        await(() -> count("SELECT count(*) FROM invoice_lines l JOIN invoices i ON i.id = l.invoice_id "
                + "WHERE i.encounter_id = '" + encounter + "'") == 2, "two charges");
        Map<String, Object> lab = jdbc.queryForMap("SELECT * FROM invoice_lines WHERE source_id = ?", labOrder);
        assertThat(lab.get("status")).isEqualTo("PRICED");
        assertThat((BigDecimal) lab.get("unit_price")).isEqualByComparingTo("150.00");
        assertThat(lab.get("tariff_id")).isEqualTo(cbc);
        assertThat(lab.get("description")).isEqualTo("Complete blood count");
        assertThat(lab.get("added_by_name")).isEqualTo("Abebe Kebede");
        Map<String, Object> med = jdbc.queryForMap("SELECT * FROM invoice_lines WHERE source_type = 'PRESCRIPTION_ITEM'");
        assertThat((BigDecimal) med.get("line_total")).isEqualByComparingTo("262.50");
        assertThat(med.get("description")).isEqualTo("Amoxicillin 500 mg capsule");
        assertThat(med.get("service_date").toString()).isEqualTo("2027-01-04");
        Map<String, Object> invoice = jdbc.queryForMap("SELECT * FROM invoices WHERE encounter_id = ?", encounter);
        assertThat((BigDecimal) invoice.get("patient_total")).isEqualByComparingTo("412.50");
        assertThat(invoice.get("currency")).isEqualTo("ETB");
        assertThat(invoice.get("patient_id")).isEqualTo(patient);
        assertThat(count("SELECT count(*) FROM invoice_lines WHERE source_id = '" + medOrder + "'")).isZero();
        assertThat(count("SELECT count(*) FROM invoice_lines WHERE source_id = '" + oldLab + "'")).isZero();

        Properties p = new Properties();
        p.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers());
        p.put(ConsumerConfig.GROUP_ID_CONFIG, "dlq-reader-" + UUID.randomUUID());
        p.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        try (KafkaConsumer<String, String> dlq = new KafkaConsumer<>(p, new StringDeserializer(), new StringDeserializer())) {
            dlq.subscribe(List.of("selam.dlq"));
            Instant deadline = Instant.now().plusSeconds(30);
            boolean tariffFound = false;
            boolean labFound = false;
            boolean dispensingFound = false;
            while (!(tariffFound && labFound && dispensingFound) && Instant.now().isBefore(deadline)) {
                for (var r : dlq.poll(Duration.ofMillis(500))) {
                    tariffFound |= r.value().contains(badTariff.toString());
                    labFound |= r.value().contains(oldLab.toString());
                    dispensingFound |= r.value().contains(brokenItem.toString());
                }
            }
            assertThat(tariffFound).as("the negative price is in selam.dlq").isTrue();
            assertThat(labFound).as("the version 1 lab order is in selam.dlq").isTrue();
            assertThat(dispensingFound).as("the unreadable quantity is in selam.dlq").isTrue();
        }
    }

    Map<String, Object> tariff(UUID id, String code, String name, String amount, String from) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("tariffId", id.toString());
        e.put("organizationId", org.toString());
        e.put("serviceId", UUID.randomUUID().toString());
        e.put("serviceCode", code);
        e.put("serviceName", name);
        e.put("facilityId", null);
        e.put("payerCategory", "CASH");
        e.put("amount", new BigDecimal(amount)); // a JSON number, as the organisation service writes it
        e.put("currency", "ETB");
        e.put("effectiveFrom", from);
        e.put("effectiveTo", null);
        return e;
    }

    Map<String, Object> placed(UUID order, UUID encounter, UUID patient, String type, String code) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("orderId", order.toString());
        e.put("encounterId", encounter.toString());
        e.put("organizationId", org.toString());
        e.put("facilityId", bole.toString());
        e.put("patientId", patient.toString());
        e.put("orderType", type);
        e.put("itemCode", code);
        e.put("itemName", "Complete blood count");
        e.put("priority", "ROUTINE");
        e.put("orderedBy", UUID.randomUUID().toString());
        e.put("orderedByName", "Abebe Kebede");
        e.put("orderedAt", "2027-01-04T05:10:00Z");
        return e;
    }

    Map<String, Object> verified(UUID encounter, UUID patient, UUID item, String quantity) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("prescriptionId", UUID.randomUUID().toString());
        e.put("prescriptionItemId", item.toString());
        e.put("encounterId", encounter.toString());
        e.put("patientId", patient.toString());
        e.put("organizationId", org.toString());
        e.put("facilityId", bole.toString());
        e.put("medicineCode", "AMOX500");
        e.put("medicineName", "Amoxicillin 500 mg capsule");
        e.put("quantity", quantity);
        e.put("verifiedBy", UUID.randomUUID().toString());
        e.put("verifiedByName", "Hirut Tesfaye");
        // 23:30 UTC on the 3rd is the morning of the 4th in Addis Ababa.
        e.put("verifiedAt", "2027-01-03T23:30:00Z");
        return e;
    }

    int count(String sql) {
        return jdbc.queryForObject(sql, Integer.class);
    }

    void send(String topic, UUID key, String type, int version, Map<String, Object> payload) throws Exception {
        ProducerRecord<String, String> r = new ProducerRecord<>(topic, key.toString(), json.writeValueAsString(payload));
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
