package health.selam.hms.common.outbox;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.Test;

class OutboxPublisherTest {

    static String header(ProducerRecord<String, String> r, String name) {
        var h = r.headers().lastHeader(name);
        return h == null ? null : new String(h.value(), StandardCharsets.UTF_8);
    }

    @Test
    void theMessageSaysWhatTheEventIs() {
        UUID id = UUID.randomUUID();
        UUID facility = UUID.randomUUID();
        UUID org = UUID.randomUUID();
        Instant at = Instant.parse("2026-12-19T08:00:00Z");
        OutboxEvent event = new OutboxEvent(id, "facility", facility, "FacilityChanged", 2, org, null,
                "{\"code\":\"BOLE\"}", "corr-1", at);

        ProducerRecord<String, String> r = OutboxPublisher.toRecord("selam.facility", event);

        assertThat(r.topic()).isEqualTo("selam.facility");
        assertThat(r.key()).isEqualTo(facility.toString());
        assertThat(r.value()).isEqualTo("{\"code\":\"BOLE\"}");
        assertThat(header(r, OutboxPublisher.EVENT_ID)).isEqualTo(id.toString());
        assertThat(header(r, OutboxPublisher.EVENT_TYPE)).isEqualTo("FacilityChanged");
        assertThat(header(r, OutboxPublisher.EVENT_VERSION)).isEqualTo("2");
        assertThat(header(r, OutboxPublisher.ORGANIZATION_ID)).isEqualTo(org.toString());
        assertThat(header(r, OutboxPublisher.OCCURRED_AT)).isEqualTo("2026-12-19T08:00:00Z");
        assertThat(header(r, OutboxPublisher.CORRELATION_ID)).isEqualTo("corr-1");
    }

    @Test
    void noCorrelationHeaderWhenThereIsNone() {
        OutboxEvent event = new OutboxEvent(UUID.randomUUID(), "audit", UUID.randomUUID(), "AuditRecorded", 1,
                UUID.randomUUID(), null, "{}", null, Instant.now());
        assertThat(header(OutboxPublisher.toRecord("selam.audit", event), OutboxPublisher.CORRELATION_ID)).isNull();
    }
}
