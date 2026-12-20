package health.selam.hms.clinical.access;

import com.fasterxml.jackson.databind.ObjectMapper;
import health.selam.hms.common.events.EventMessage;
import java.util.Map;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Admissions from the admission service, so the ward's staff are in the care
 * team of the patients lying there. Only identifiers and the state are kept.
 */
@Component
public class StayConsumer {

    private static final Map<String, String> STATES = Map.of("PatientAdmitted", "ADMITTED",
            "PatientTransferred", "ADMITTED", "PatientDischarged", "DISCHARGED");

    private final CareAccessStore store;
    private final ObjectMapper mapper;

    public StayConsumer(CareAccessStore store, ObjectMapper mapper) {
        this.store = store;
        this.mapper = mapper;
    }

    @KafkaListener(id = "clinical-stays", topics = "${selam.clinical.admission-topic:selam.admission}")
    public void onAdmission(ConsumerRecord<String, String> message) {
        String state = STATES.get(EventMessage.type(message));
        if (state == null) {
            return;
        }
        EventMessage e = EventMessage.read(message, mapper);
        e.requireVersion("1", "is not a version this service reads.");
        store.stay(e.uuid("admissionId"), e.uuid("organizationId"), e.uuid("facilityId"), e.uuid("patientId"),
                state, e.occurredAt());
    }
}
