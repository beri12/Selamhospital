package health.selam.hms.common.facility;

import com.fasterxml.jackson.databind.ObjectMapper;
import health.selam.hms.common.events.EventMessage;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Keeps facility_reference in step with the organisation service.
 *
 * Off unless the service sets {@code selam.facilities.reference=true}. A
 * service that turns it on owns a facility_reference table in its own schema
 * (see the patient service's V4 migration) and consumes selam.facility from
 * the beginning, which is compacted so the latest state of every facility is
 * always there to read.
 *
 * FacilityRegistered (version 1) and FacilityChanged (version 2) both carry the
 * facility's whole state. An event type this service does not use is skipped.
 * A message that claims to be one of these but cannot be read is refused to the
 * dead letter topic. FacilityChanged version 1 lacked the code; it is refused
 * the same way rather than guessed at.
 */
@Component
@ConditionalOnProperty(prefix = "selam.facilities", name = "reference", havingValue = "true")
public class FacilityEventConsumer {

    private static final Logger log = LoggerFactory.getLogger(FacilityEventConsumer.class);

    private final FacilityReferences references;
    private final ObjectMapper mapper;

    public FacilityEventConsumer(FacilityReferences references, ObjectMapper mapper) {
        this.references = references;
        this.mapper = mapper;
    }

    @KafkaListener(id = "${spring.application.name}-facility-reference",
            topics = "${selam.facilities.topic:selam.facility}",
            groupId = "${spring.kafka.consumer.group-id:${spring.application.name}}")
    public void onMessage(ConsumerRecord<String, String> message) {
        String type = EventMessage.type(message);
        if (!type.equals("FacilityRegistered") && !type.equals("FacilityChanged")) {
            log.debug("Facility event {} is not used here", type);
            return;
        }
        EventMessage event = EventMessage.read(message, mapper);
        if (type.equals("FacilityChanged")) {
            event.requireVersion("2", "does not carry the facility code.");
        }
        FacilityReference facility = new FacilityReference(
                event.uuid("facilityId"), event.uuid("organizationId"), event.optionalUuid("parentId"),
                event.text("code", 40), event.text("name", 160), event.text("type", 40),
                type.equals("FacilityRegistered") ? "ACTIVE" : event.text("status", 20),
                event.optionalZone("timeZone"));
        if (!references.apply(facility, event.occurredAt())) {
            log.info("Facility {} event from {} is older than the state held; kept the newer state",
                    facility.facilityId(), event.occurredAt());
        }
    }
}
