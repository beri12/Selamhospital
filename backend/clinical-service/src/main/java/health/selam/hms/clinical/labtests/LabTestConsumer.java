package health.selam.hms.clinical.labtests;

import com.fasterxml.jackson.databind.ObjectMapper;
import health.selam.hms.clinical.labtests.LabTestReferences.LabTest;
import health.selam.hms.common.events.EventMessage;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * LabTestChanged from the laboratory service's catalogue. Unreadable events go
 * to the dead letter topic through the shared error handler.
 */
@Component
public class LabTestConsumer {

    private final LabTestReferences tests;
    private final ObjectMapper mapper;

    public LabTestConsumer(LabTestReferences tests, ObjectMapper mapper) {
        this.tests = tests;
        this.mapper = mapper;
    }

    @KafkaListener(id = "clinical-lab-tests", topics = "${selam.clinical.lab-test-topic:selam.lab-test}")
    public void onLabTest(ConsumerRecord<String, String> message) {
        if (!EventMessage.type(message).equals("LabTestChanged")) {
            return;
        }
        EventMessage e = EventMessage.read(message, mapper);
        e.requireVersion("1", "is not a version this service reads.");
        tests.apply(new LabTest(e.uuid("testId"), e.uuid("organizationId"), e.text("code", 60), e.text("name", 255),
                e.text("specimenType", 60), e.bool("active"), e.wholeNumber("version")));
    }
}
