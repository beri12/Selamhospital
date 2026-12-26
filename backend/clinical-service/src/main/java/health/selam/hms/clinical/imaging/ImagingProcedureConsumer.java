package health.selam.hms.clinical.imaging;

import com.fasterxml.jackson.databind.ObjectMapper;
import health.selam.hms.clinical.imaging.ImagingProcedureReferences.ImagingProcedure;
import health.selam.hms.common.events.EventMessage;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * ImagingProcedureChanged from the radiology service's catalogue. Unreadable
 * events go to the dead letter topic through the shared error handler.
 */
@Component
public class ImagingProcedureConsumer {

    private final ImagingProcedureReferences procedures;
    private final ObjectMapper mapper;

    public ImagingProcedureConsumer(ImagingProcedureReferences procedures, ObjectMapper mapper) {
        this.procedures = procedures;
        this.mapper = mapper;
    }

    @KafkaListener(id = "clinical-imaging-procedures",
            topics = "${selam.clinical.imaging-procedure-topic:selam.imaging-procedure}")
    public void onProcedure(ConsumerRecord<String, String> message) {
        if (!EventMessage.type(message).equals("ImagingProcedureChanged")) {
            return;
        }
        EventMessage e = EventMessage.read(message, mapper);
        e.requireVersion("1", "is not a version this service reads.");
        procedures.apply(new ImagingProcedure(e.uuid("procedureId"), e.uuid("organizationId"), e.text("code", 60),
                e.text("name", 255), e.text("modality", 4), e.text("contrast", 10), e.bool("active"),
                e.wholeNumber("version")));
    }
}
