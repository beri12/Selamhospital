package health.selam.hms.admission;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

class AdmissionFlowIT extends AdmissionIT {

    @Test
    @DisplayName("Request, admit, move, sign the summary, clear the bill, discharge; the beds follow")
    void admissionToDischarge() {
        JsonNode medical = ward("Medical ward A", "MEDICAL", "A1", "A2");
        String a1 = bedId(medical, "A1");
        String a2 = bedId(medical, "A2");
        UUID patient = PATIENTS.patient("ACTIVE", "F", 54);

        String request = request(patient, "URGENT");
        JsonNode waiting = data(get("/api/v1/admissions/requests", nurse));
        assertThat(waiting).hasSize(1);
        assertThat(waiting.get(0).get("requestedByName").asText()).isEqualTo("Abebe Kebede");

        JsonNode admission = data(admit(nurse, request, a1));
        String id = admission.get("id").asText();
        assertThat(admission.get("status").asText()).isEqualTo("ADMITTED");
        assertThat(admission.get("attendingDoctorName").asText()).as("the doctor who asked").isEqualTo("Abebe Kebede");
        assertThat(admission.get("current").get("bedLabel").asText()).isEqualTo("A1");
        assertThat(bed(a1).get("status").asText()).isEqualTo("OCCUPIED");
        assertThat(bed(a1).get("occupant").get("patientId").asText()).isEqualTo(patient.toString());
        assertThat(data(get("/api/v1/admissions/requests", nurse))).as("the request is allocated").isEmpty();

        CLOCK.advance(Duration.ofHours(20));
        assertThat(code(post("/api/v1/admissions/" + id + "/transfer", nurse, Map.of("bedId", a1,
                "reason", "Moved for nothing")))).isEqualTo("SAME_BED");
        JsonNode moved = data(post("/api/v1/admissions/" + id + "/transfer", nurse, Map.of("bedId", a2,
                "reason", "Nearer the nursing station")));
        assertThat(moved.get("current").get("bedLabel").asText()).isEqualTo("A2");
        assertThat(moved.get("stays")).hasSize(2);
        assertThat(moved.get("transfers").get(0).get("reason").asText()).isEqualTo("Nearer the nursing station");
        assertThat(bed(a1).get("status").asText()).as("cleaned before anyone else lies there").isEqualTo("CLEANING");
        assertThat(bed(a1).get("occupant").isNull()).isTrue();

        assertThat(code(post("/api/v1/admissions/" + id + "/discharge", nurse, Map.of("destination", "HOME"))))
                .isEqualTo("SUMMARY_REQUIRED");
        assertThat(post("/api/v1/admissions/" + id + "/discharge-summary", nurse,
                Map.of("summary", "Treated with IV ceftriaxone, improved, home on oral therapy.")).getStatusCode().value())
                .as("a nurse does not sign the discharge summary").isEqualTo(403);
        data(post("/api/v1/admissions/" + id + "/discharge-summary", doctor,
                Map.of("summary", "Treated with IV ceftriaxone, improved, home on oral amoxicillin for 5 days.")));
        assertThat(code(post("/api/v1/admissions/" + id + "/discharge-summary", doctor,
                Map.of("summary", "A second version written over the first one.")))).isEqualTo("SUMMARY_SIGNED");
        assertThat(data(get("/api/v1/admissions/" + id, nurse)).get("status").asText()).isEqualTo("DISCHARGE_PLANNED");

        assertThat(code(post("/api/v1/admissions/" + id + "/discharge", nurse, Map.of("destination", "HOME"))))
                .isEqualTo("CLEARANCE_REQUIRED");
        assertThat(code(post("/api/v1/admissions/" + id + "/financial-clearance", cashier,
                Map.of("basis", "DEFERRED", "reference", "Family to pay next week")))).isEqualTo("SUPERVISOR_REQUIRED");
        data(post("/api/v1/admissions/" + id + "/financial-clearance", cashier,
                Map.of("basis", "PAID", "reference", "BOLE-INV-2027-000042")));

        JsonNode discharged = data(post("/api/v1/admissions/" + id + "/discharge", nurse, Map.of("destination", "HOME")));
        assertThat(discharged.get("status").asText()).isEqualTo("DISCHARGED");
        assertThat(discharged.get("current").isNull()).isTrue();
        assertThat(discharged.get("clearedByName").asText()).isEqualTo("Tigist Alemu");
        assertThat(bed(a2).get("status").asText()).isEqualTo("CLEANING");
        assertThat(code(post("/api/v1/admissions/" + id + "/transfer", nurse, Map.of("bedId", a1,
                "reason", "After discharge")))).isEqualTo("DISCHARGED");

        data(post("/api/v1/beds/" + a2 + "/status", nurse, Map.of("status", "FREE")));
        assertThat(bed(a2).get("status").asText()).isEqualTo("FREE");

        List<String> events = jdbc.queryForList("SELECT event_type FROM outbox_event WHERE aggregate_id = ?::uuid "
                + "ORDER BY occurred_at", String.class, id);
        assertThat(events).containsExactly("PatientAdmitted", "PatientTransferred", "PatientDischarged");
        String payload = jdbc.queryForObject("SELECT payload::text FROM outbox_event WHERE aggregate_id = ?::uuid "
                + "AND event_type = 'PatientAdmitted'", String.class, id);
        assertThat(payload).contains(patient.toString()).doesNotContain("pneumonia");

        UUID admissionId = UUID.fromString(id);
        assertThatThrownBy(() -> jdbc.update("UPDATE admissions SET discharge_destination = 'REFERRED' WHERE id = ?",
                admissionId)).hasMessageContaining("discharged");
        assertThatThrownBy(() -> jdbc.update("DELETE FROM bed_transfers WHERE admission_id = ?", admissionId))
                .hasMessageContaining("kept as written");
    }

    @Test
    @DisplayName("One patient to a bed, one live admission per patient, one waiting request per patient")
    void noDuplicates() throws Exception {
        JsonNode w = ward("Surgical ward", "SURGICAL", "S1", "S2");
        String s1 = bedId(w, "S1");
        UUID first = PATIENTS.patient("ACTIVE", "M", 40);
        UUID second = PATIENTS.patient("ACTIVE", "F", 33);
        String r1 = request(first, "ROUTINE");
        assertThat(code(post("/api/v1/admissions/requests", doctor, Map.of("patientId", first.toString(),
                "wardType", "MEDICAL", "urgency", "ROUTINE", "reason", "The same patient asked for twice"))))
                .isEqualTo("REQUEST_WAITING");
        String r2 = request(second, "EMERGENCY");
        assertThat(data(get("/api/v1/admissions/requests", nurse)).get(0).get("urgency").asText())
                .as("emergencies first").isEqualTo("EMERGENCY");

        // Two nurses put two patients in the same bed at the same moment.
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<ResponseEntity<String>>> results = pool.invokeAll(List.<Callable<ResponseEntity<String>>>of(
                    () -> admit(nurse, r1, s1), () -> admit(admin, r2, s1)));
            int created = 0;
            for (Future<ResponseEntity<String>> f : results) {
                ResponseEntity<String> r = f.get();
                if (r.getStatusCode().value() == 201) {
                    created++;
                } else {
                    assertThat(code(r)).isEqualTo("BED_NOT_FREE");
                }
            }
            assertThat(created).isEqualTo(1);
        } finally {
            pool.shutdown();
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM bed_assignments WHERE bed_id = ?::uuid "
                + "AND released_at IS NULL", Integer.class, s1)).isEqualTo(1);

        UUID admitted = UUID.fromString(bed(s1).get("occupant").get("patientId").asText());
        String again = request(admitted, "URGENT");
        assertThat(code(admit(nurse, again, bedId(w, "S2")))).isEqualTo("ALREADY_ADMITTED");
        assertThat(code(post("/api/v1/beds/" + s1 + "/status", nurse, Map.of("status", "FREE"))))
                .isEqualTo("BED_OCCUPIED");
    }

    @Test
    @DisplayName("Permissions, branches, patients who cannot be admitted, and beds out of use")
    void refusals() {
        JsonNode w = ward("Maternity", "MATERNITY", "M1", "M2");
        String m1 = bedId(w, "M1");
        UUID patient = PATIENTS.patient("ACTIVE", "F", 28);

        assertThat(post("/api/v1/admissions/requests", nurse, Map.of("patientId", patient.toString(),
                "wardType", "MATERNITY", "urgency", "URGENT", "reason", "Labour, 6 cm dilated")).getStatusCode().value())
                .as("nurses admit; doctors ask").isEqualTo(403);
        assertThat(post("/api/v1/wards", nurse, Map.of("name", "Pop-up ward", "wardType", "MEDICAL"))
                .getStatusCode().value()).isEqualTo(403);
        assertThat(code(post("/api/v1/admissions/requests", doctor, Map.of("patientId",
                PATIENTS.patient("DECEASED", "M", 80).toString(), "wardType", "MEDICAL", "urgency", "ROUTINE",
                "reason", "Should never be admitted")))).isEqualTo("PATIENT_DECEASED");
        assertThat(code(post("/api/v1/wards", admin, Map.of("name", "Maternity", "wardType", "MATERNITY"))))
                .isEqualTo("WARD_EXISTS");

        String request = request(patient, "URGENT");
        assertThat(code(admit(piassaNurse, request, m1))).as("another branch's request").isEqualTo("REQUEST_NOT_FOUND");
        assertThat(data(get("/api/v1/wards", piassaNurse))).as("another branch's beds").isEmpty();

        assertThat(code(post("/api/v1/beds/" + m1 + "/status", nurse, Map.of("status", "OUT_OF_SERVICE"))))
                .isEqualTo("NOTE_REQUIRED");
        data(post("/api/v1/beds/" + m1 + "/status", nurse, Map.of("status", "OUT_OF_SERVICE", "note", "Broken rail")));
        assertThat(code(admit(nurse, request, m1))).isEqualTo("BED_NOT_FREE");
        assertThat(post("/api/v1/beds/" + m1 + "/status", nurse, Map.of("status", "OCCUPIED")).getStatusCode().value())
                .as("only an admission occupies a bed").isEqualTo(400);

        data(post("/api/v1/admissions/requests/" + request + "/cancel", doctor, Map.of("reason", "Delivered in casualty")));
        assertThat(code(admit(nurse, request, bedId(w, "M2")))).isEqualTo("REQUEST_CLOSED");
    }
}
