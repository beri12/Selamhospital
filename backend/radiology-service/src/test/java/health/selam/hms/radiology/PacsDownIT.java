package health.selam.hms.radiology;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** A PACS that does not answer: bookings still stand and say so; searches fail plainly. */
class PacsDownIT extends RadiologyIT {

    @DynamicPropertySource
    static void pacs(DynamicPropertyRegistry registry) {
        registry.add("selam.radiology.pacs.dicomweb-url", () -> "http://127.0.0.1:9/dicom-web");
        registry.add("selam.radiology.pacs.worklist", () -> "orthanc");
        registry.add("selam.radiology.pacs.orthanc-url", () -> "http://127.0.0.1:9");
        registry.add("selam.radiology.pacs.timeout", () -> "1s");
    }

    @Test
    @DisplayName("The booking stands with the worklist marked failed; searching says the PACS is down")
    void down() {
        define("CT-HEAD", "CT", "NONE");
        UUID patient = PATIENTS.registered("Almaz", "Kebede", "FEMALE", "1972-03-01", bole, "BOLE-000123");
        UUID id = order(patient, "CT-HEAD", "ROUTINE");
        JsonNode booked = data(post("/api/v1/radiology/exams/" + id + "/schedule", radiographer,
                Map.of("scheduledAt", NOW.toString(), "room", "CT 1")));
        assertThat(booked.get("status").asText()).isEqualTo("SCHEDULED");
        assertThat(booked.get("worklistStatus").asText()).isEqualTo("FAILED");
        assertThat(booked.get("worklistError").asText()).contains("could not be reached");
        assertThat(booked.get("worklistError").asText()).doesNotContain("127.0.0.1");
        assertThat(code(post("/api/v1/radiology/exams/" + id + "/worklist", radiographer, null))).isNull();

        data(post("/api/v1/radiology/exams/" + id + "/arrive", radiographer, Map.of("identityConfirmed", true)));
        data(post("/api/v1/radiology/exams/" + id + "/start", radiographer, null));
        var search = post("/api/v1/radiology/exams/" + id + "/images/check", radiographer, null);
        assertThat(search.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(code(search)).isEqualTo("PACS_UNAVAILABLE");
        // Completing does not wait for the PACS.
        assertThat(data(post("/api/v1/radiology/exams/" + id + "/complete", radiographer, null)).get("status")
                .asText()).isEqualTo("COMPLETED");
    }
}
