package health.selam.hms.audit;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import health.selam.hms.audit.store.AuditRecord;
import health.selam.hms.audit.store.AuditStore;
import health.selam.hms.common.audit.AuditEvent;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPublicKey;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.function.Supplier;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.serialization.StringDeserializer;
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
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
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
import org.testcontainers.kafka.KafkaContainer;

/**
 * The audit trail end to end: a real broker, a real database, and the outbox
 * path every service uses. Each test uses its own organisation.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AuditTrailIT {

    static final String ISSUER = "http://identity.test";
    static final String TOPIC = "selam.audit";
    static final String DEAD_LETTER = "selam.dlq";
    static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");
    static final KafkaContainer kafka = new KafkaContainer("apache/kafka-native:3.8.0");
    static final KeyPair KEYS;

    static {
        postgres.start();
        kafka.start();
        try (AdminClient admin = AdminClient.create(Map.of("bootstrap.servers", kafka.getBootstrapServers()))) {
            admin.createTopics(List.of(new NewTopic(TOPIC, 3, (short) 1), new NewTopic(DEAD_LETTER, 1, (short) 1)))
                    .all().get();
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
        registry.add("spring.kafka.bootstrap-servers", kafka::getBootstrapServers);
        registry.add("selam.events.publish-interval-ms", () -> "200");
        registry.add("selam.audit.retry-max-interval-ms", () -> "1000");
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
    AuditStore store;

    @Autowired
    KafkaTemplate<String, String> producer;

    record User(UUID id, UUID org, List<UUID> facilities, List<String> roles, List<String> permissions) {}

    @Test
    @DisplayName("Each row is stored once however often it arrives; malformed messages go to the dead letter topic")
    void consumesIdempotentlyAndRefusesMalformedMessages() throws Exception {
        UUID org = UUID.randomUUID();
        AuditEvent read = event(org, "PATIENT_READ", "patient", AuditEvent.SUCCEEDED);
        String message = json.writeValueAsString(read);

        producer.send(TOPIC, read.id().toString(), message).get();
        producer.send(TOPIC, read.id().toString(), message).get(); // Kafka delivers at least once

        String marker = UUID.randomUUID().toString();
        producer.send(TOPIC, marker, "not json " + marker).get();
        AuditEvent tooLong = event(org, "X".repeat(81), "patient", AuditEvent.SUCCEEDED);
        producer.send(TOPIC, marker, json.writeValueAsString(tooLong)).get();
        AuditEvent noOrganisation = new AuditEvent(UUID.randomUUID(), null, null, null, "PATIENT_READ", "patient",
                null, "treatment", false, "test", marker, null, null, Instant.now(), AuditEvent.SUCCEEDED);
        producer.send(TOPIC, marker, json.writeValueAsString(noOrganisation)).get();

        // A malformed message does not hold up the rows behind it on the same partition.
        AuditEvent after = event(org, "PATIENT_UPDATE", "patient", AuditEvent.DENIED);
        producer.send(TOPIC, marker, json.writeValueAsString(after)).get();

        await(() -> rowsFor(org) == 2, "both well formed rows stored");
        Thread.sleep(1500); // give the duplicate every chance to be stored twice
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit_events WHERE id = ?", Long.class, read.id()))
                .isEqualTo(1);
        Map<String, Object> stored = jdbc.queryForMap(
                "SELECT action, outcome, organization_id, occurred_at, received_at FROM audit_events WHERE id = ?",
                after.id());
        assertThat(stored.get("action")).isEqualTo("PATIENT_UPDATE");
        assertThat(stored.get("outcome")).isEqualTo("DENIED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit_events WHERE organization_id = ?", Long.class,
                org)).isEqualTo(2);

        // The three refused messages are on the dead letter topic, unchanged, with the reason attached.
        List<ConsumerRecord<String, String>> dead = deadLetters(marker, 3);
        assertThat(dead).hasSize(3);
        assertThat(dead.get(0).value()).isEqualTo("not json " + marker);
        assertThat(dead).allSatisfy(r -> {
            assertThat(header(r, "kafka_dlt-original-topic")).isEqualTo(TOPIC);
            assertThat(header(r, "kafka_dlt-exception-cause-fqcn")).endsWith("InvalidAuditMessage");
        });

        // The trail cannot be edited or deleted, even by the service that writes it.
        jdbc.update("UPDATE audit_events SET action = 'CHANGED' WHERE id = ?", read.id());
        jdbc.update("DELETE FROM audit_events WHERE id = ?", read.id());
        assertThat(jdbc.queryForObject("SELECT action FROM audit_events WHERE id = ?", String.class, read.id()))
                .isEqualTo("PATIENT_READ");
    }

    @Test
    @DisplayName("Searching is limited to the reader's organisation and facilities, and is itself audited")
    void searchIsScopedAndAudited() throws Exception {
        UUID org = UUID.randomUUID();
        UUID bole = UUID.randomUUID();
        UUID kality = UUID.randomUUID();
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        store.storeOnce(row(org, bole, "PATIENT_READ", now.minusSeconds(30)));
        store.storeOnce(row(org, kality, "PATIENT_READ", now.minusSeconds(20)));
        store.storeOnce(row(org, null, "SIGN_IN", now.minusSeconds(10)));
        UUID otherOrg = UUID.randomUUID();
        store.storeOnce(row(otherOrg, bole, "PATIENT_READ", now.minusSeconds(5)));

        User admin = new User(UUID.randomUUID(), org, List.of(), List.of("ORG_ADMIN"), List.of("audit.read"));
        User auditor = new User(UUID.randomUUID(), org, List.of(bole), List.of("AUDITOR"), List.of("audit.read"));
        User nurse = new User(UUID.randomUUID(), org, List.of(bole), List.of("NURSE"), List.of("patient.read"));

        JsonNode all = data(get("/api/v1/audit/events", admin));
        assertThat(all.path("totalItems").asLong()).isEqualTo(3);
        assertThat(all.path("items").get(0).path("action").asText()).isEqualTo("SIGN_IN"); // newest first

        JsonNode scoped = data(get("/api/v1/audit/events", auditor));
        assertThat(scoped.path("totalItems").asLong()).isEqualTo(1);
        assertThat(scoped.path("items").get(0).path("facilityId").asText()).isEqualTo(bole.toString());
        // Asking for another facility by name does not widen the scope.
        assertThat(data(get("/api/v1/audit/events?facilityId=" + kality, auditor)).path("totalItems").asLong())
                .isZero();

        assertThat(data(get("/api/v1/audit/events?action=PATIENT_READ&size=1", admin)).path("totalPages").asInt())
                .isEqualTo(2);
        assertThat(get("/api/v1/audit/events", nurse).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        ResponseEntity<String> tooLong = get("/api/v1/audit/events?from=2024-01-01T00:00:00Z&to=2026-01-01T00:00:00Z",
                admin);
        assertThat(tooLong.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(json.readTree(tooLong.getBody()).path("error").path("code").asText()).isEqualTo("RANGE_TOO_LONG");

        // Every search went through this service's outbox, the broker and the consumer, like every other
        // service's audit rows do. The administrator made three (one refused for its range), the auditor two;
        // the nurse was refused before any search ran.
        await(() -> jdbc.queryForObject("SELECT count(*) FROM outbox_event WHERE aggregate_type = 'audit' "
                + "AND published_at IS NULL AND organization_id = ?", Long.class, org) == 0
                && jdbc.queryForObject("SELECT count(*) FROM audit_events WHERE organization_id = ? "
                + "AND action = 'AUDIT_SEARCH'", Long.class, org) >= 5, "every search reached the trail");
        List<Map<String, Object>> searches = jdbc.queryForList("""
                SELECT user_id, outcome, count(*) AS n FROM audit_events
                WHERE organization_id = ? AND action = 'AUDIT_SEARCH' AND source_application = 'audit-service'
                GROUP BY user_id, outcome""", org);
        assertThat(searches).extracting(r -> r.get("user_id") + " " + r.get("outcome") + " " + r.get("n"))
                .containsExactlyInAnyOrder(admin.id() + " SUCCEEDED 2", admin.id() + " FAILED 1",
                        auditor.id() + " SUCCEEDED 2");
    }

    // ---------------------------------------------------------------------------------------------

    static AuditEvent event(UUID org, String action, String type, String outcome) {
        return new AuditEvent(UUID.randomUUID(), UUID.randomUUID(), org, UUID.randomUUID(), action, type,
                UUID.randomUUID().toString(), "treatment", false, "patient-service", UUID.randomUUID().toString(),
                null, null, Instant.now(), outcome);
    }

    static AuditRecord row(UUID org, UUID facility, String action, Instant at) {
        return new AuditRecord(UUID.randomUUID(), UUID.randomUUID(), org, facility, action, "patient",
                UUID.randomUUID().toString(), "treatment", false, "patient-service", null, null, null, at,
                AuditEvent.SUCCEEDED, null);
    }

    long rowsFor(UUID org) {
        Long n = jdbc.queryForObject("SELECT count(*) FROM audit_events WHERE organization_id = ?", Long.class, org);
        return n == null ? 0 : n;
    }

    static void await(Supplier<Boolean> condition, String what) throws InterruptedException {
        Instant deadline = Instant.now().plus(Duration.ofSeconds(45));
        while (Instant.now().isBefore(deadline)) {
            if (Boolean.TRUE.equals(condition.get())) {
                return;
            }
            Thread.sleep(250);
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

    static String header(ConsumerRecord<String, String> record, String name) {
        Header h = record.headers().lastHeader(name);
        return h == null ? null : new String(h.value(), StandardCharsets.UTF_8);
    }

    ResponseEntity<String> get(String path, User user) {
        http.getRestTemplate().setRequestFactory(new JdkClientHttpRequestFactory());
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token(user));
        return http.exchange(path, HttpMethod.GET, new HttpEntity<>(headers), String.class);
    }

    JsonNode data(ResponseEntity<String> response) throws Exception {
        assertThat(response.getStatusCode()).as(response.getBody()).isEqualTo(HttpStatus.OK);
        return json.readTree(response.getBody()).path("data");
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
}
