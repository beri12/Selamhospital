package health.selam.hms.clinical.medicines;

import com.fasterxml.jackson.databind.ObjectMapper;
import health.selam.hms.clinical.medicines.MedicineReferences.Medicine;
import health.selam.hms.common.events.EventMessage;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * MedicineChanged from the pharmacy's formulary. Unreadable events go to the
 * dead letter topic through the shared error handler.
 */
@Component
public class MedicineConsumer {

    private final MedicineReferences medicines;
    private final ObjectMapper mapper;

    public MedicineConsumer(MedicineReferences medicines, ObjectMapper mapper) {
        this.medicines = medicines;
        this.mapper = mapper;
    }

    @KafkaListener(id = "clinical-medicines", topics = "${selam.clinical.medicine-topic:selam.medicine}")
    public void onMedicine(ConsumerRecord<String, String> message) {
        if (!EventMessage.type(message).equals("MedicineChanged")) {
            return;
        }
        EventMessage e = EventMessage.read(message, mapper);
        e.requireVersion("1", "is not a version this service reads.");
        medicines.apply(new Medicine(e.uuid("medicineId"), e.uuid("organizationId"), e.text("code", 60),
                e.text("name", 255), e.text("unitOfIssue", 40), e.optionalText("drugClass", 80),
                e.bool("controlled"), e.bool("active"), e.wholeNumber("version")));
    }
}
