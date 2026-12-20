package health.selam.hms.clinical;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import health.selam.hms.common.facility.FacilityReference;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/** Triage over HTTP: recording, flags, refusals and facility isolation. */
class TriageFlowIT extends ClinicalIT {

    @Test
    @DisplayName("A nurse records complaint, vitals and the level they chose; adult values are flagged, the queue is told")
    void recordsTriage() {
        UUID patient = attending(PATIENTS.patient("ACTIVE", 41), bole);
        UUID ticket = UUID.randomUUID();
        Map<String, Object> body = triage(patient, "ORANGE", "Fever and cough for three days");
        body.put("ticketId", ticket);
        body.put("painScore", 4);
        body.put("vitals", Map.of("temperature", 39.2, "pulse", 132, "respiration", 18, "systolic", 118,
                "diastolic", 76, "oxygenSaturation", 93, "weight", 61.5));

        ResponseEntity<String> created = post("/api/v1/triage", nurse, body);
        assertThat(created.getStatusCode()).as(created.getBody()).isEqualTo(HttpStatus.CREATED);
        assertThat(PATIENTS.lastAuthorization).as("asked the patient service as the nurse").startsWith("Bearer ");
        JsonNode t = data(created);
        assertThat(t.get("level").asText()).as("the nurse's level, unchanged").isEqualTo("ORANGE");
        assertThat(t.get("assessedByName").asText()).isEqualTo("Meron Tadesse");
        assertThat(t.get("assessedAt").asText()).isEqualTo("2027-01-04T05:10:00Z");
        assertThat(t.get("adultBands").asBoolean()).isTrue();
        assertThat(t.get("ticketId").asText()).isEqualTo(ticket.toString());
        Map<String, String> flags = new HashMap<>();
        Map<String, String> units = new HashMap<>();
        t.get("vitals").forEach(v -> {
            flags.put(v.get("kind").asText(), v.get("flag").isNull() ? "-" : v.get("flag").asText());
            units.put(v.get("kind").asText(), v.get("unit").asText() + " " + v.get("value").asText());
        });
        assertThat(flags).containsEntry("TEMPERATURE", "H").containsEntry("PULSE", "HH")
                .containsEntry("RESPIRATION", "-").containsEntry("OXYGEN_SATURATION", "L")
                .containsEntry("WEIGHT", "-").hasSize(7);
        assertThat(units).containsEntry("TEMPERATURE", "°C 39.2").containsEntry("WEIGHT", "kg 61.5")
                .containsEntry("SYSTOLIC_BP", "mmHg 118");

        // The event carries identifiers and the level, not the complaint or the measurements.
        List<Map<String, Object>> events = jdbc.queryForList("""
                SELECT event_type, aggregate_id, facility_id, payload::text AS payload FROM outbox_event
                WHERE aggregate_type = 'triage' AND organization_id = ?""", org);
        assertThat(events).hasSize(1);
        assertThat(events.get(0).get("event_type")).isEqualTo("TriageRecorded");
        assertThat(events.get(0).get("aggregate_id")).isEqualTo(patient);
        String payload = (String) events.get(0).get("payload");
        assertThat(payload).contains("\"level\": \"ORANGE\"").contains(ticket.toString())
                .contains("2027-01-04T05:10:00Z").doesNotContain("Fever").doesNotContain("39.2");

        // A reassessment is a new record; the newest comes first.
        CLOCK.set(NOW.plusSeconds(1200));
        post("/api/v1/triage", nurse, triage(patient, "RED", "Now drowsy"));
        JsonNode history = data(get("/api/v1/triage?patientId=" + patient, doctor));
        assertThat(history).extracting(h -> h.get("level").asText()).containsExactly("RED", "ORANGE");
        assertThat(data(get("/api/v1/triage/" + t.get("id").asText(), doctor)).get("chiefComplaint").asText())
                .isEqualTo("Fever and cough for three days");
        CLOCK.set(NOW);

        assertThatThrownBy(() -> jdbc.update("UPDATE triage_assessments SET triage_level = 'BLUE' WHERE id = ?::uuid",
                t.get("id").asText())).as("a recorded assessment cannot be changed").hasMessageContaining("append only");
        assertThatThrownBy(() -> jdbc.update("DELETE FROM triage_assessments WHERE id = ?::uuid", t.get("id").asText()))
                .hasMessageContaining("append only");
    }

    @Test
    @DisplayName("A child's or an unknown age's vitals are not flagged against adult bands")
    void noAdultBandsForChildren() {
        Map<String, Object> body = triage(attending(PATIENTS.patient("ACTIVE", 6), bole), "YELLOW", "Vomiting");
        body.put("vitals", Map.of("pulse", 128, "respiration", 30));
        JsonNode child = data(post("/api/v1/triage", nurse, body));
        assertThat(child.get("adultBands").asBoolean()).isFalse();
        child.get("vitals").forEach(v -> assertThat(v.get("flag").isNull()).isTrue());

        body = triage(attending(PATIENTS.patient("ACTIVE", null), bole), "GREEN", "Rash");
        body.put("vitals", Map.of("pulse", 140));
        assertThat(data(post("/api/v1/triage", nurse, body)).get("adultBands").asBoolean()).isFalse();
    }

    @Test
    @DisplayName("Impossible numbers, half a blood pressure, missing complaint or level, and the wrong patient are refused")
    void refusals() {
        UUID patient = attending(PATIENTS.patient("ACTIVE", 30), bole);
        assertThat(code(withVitals(patient, Map.of("temperature", 375)))).isEqualTo("VITAL_IMPLAUSIBLE");
        assertThat(read(withVitals(patient, Map.of("temperature", 375))).path("error").path("message").asText())
                .contains("25 to 45 °C");
        assertThat(code(withVitals(patient, Map.of("systolic", 120)))).isEqualTo("BLOOD_PRESSURE_INCOMPLETE");
        assertThat(code(withVitals(patient, Map.of("systolic", 80, "diastolic", 120))))
                .isEqualTo("BLOOD_PRESSURE_IMPLAUSIBLE");
        assertThat(code(post("/api/v1/triage", nurse, triage(patient, "ORANGE", " ")))).isEqualTo("VALIDATION_FAILED");
        assertThat(code(post("/api/v1/triage", nurse, triage(patient, "PURPLE", "Cough")))).isEqualTo("VALIDATION_FAILED");
        Map<String, Object> pain = triage(patient, "GREEN", "Cough");
        pain.put("painScore", 11);
        assertThat(code(post("/api/v1/triage", nurse, pain))).isEqualTo("VALIDATION_FAILED");

        assertThat(code(post("/api/v1/triage", nurse, triage(PATIENTS.patient("DECEASED", 70), "GREEN", "x"))))
                .isEqualTo("PATIENT_DECEASED");
        assertThat(code(post("/api/v1/triage", nurse, triage(PATIENTS.patient("MERGED", 70), "GREEN", "x"))))
                .isEqualTo("PATIENT_MERGED");
        assertThat(code(post("/api/v1/triage", nurse, triage(UUID.randomUUID(), "GREEN", "x"))))
                .isEqualTo("PATIENT_NOT_FOUND");
        assertThat(post("/api/v1/triage", nurse, triage(PATIENTS.atAnotherBranch(), "GREEN", "x")).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        PATIENTS.down = true;
        assertThat(post("/api/v1/triage", nurse, triage(patient, "GREEN", "x")).getStatusCode())
                .as("no triage without checking the patient").isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        PATIENTS.down = false;

        assertThat(post("/api/v1/triage", desk, triage(patient, "GREEN", "x")).getStatusCode())
                .as("a receptionist does not triage").isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(get("/api/v1/triage?patientId=" + patient, desk).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM triage_assessments WHERE organization_id = ?",
                Integer.class, org)).as("nothing refused was stored").isZero();
    }

    @Test
    @DisplayName("Another facility sees none of it; a closed or unknown facility triages no one")
    void isolation() {
        UUID patient = attending(PATIENTS.patient("ACTIVE", 30), bole);
        String id = data(post("/api/v1/triage", nurse, triage(patient, "GREEN", "Headache"))).get("id").asText();

        assertThat(get("/api/v1/triage/" + id, piassaNurse).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(code(get("/api/v1/triage?patientId=" + patient, piassaNurse)))
                .as("not attending Piassa, so not in its care team").isEqualTo("CARE_RELATIONSHIP_REQUIRED");
        String unassigned = token(UUID.randomUUID(), "x", piassa, List.of(bole), "NURSE", "triage.record");
        assertThat(get("/api/v1/triage/" + id, unassigned).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        String elsewhere = tokenIn(UUID.randomUUID(), UUID.randomUUID(), "x", bole, List.of(bole), "NURSE",
                "triage.record");
        assertThat(code(post("/api/v1/triage", elsewhere, triage(patient, "GREEN", "x")))).isEqualTo("FACILITY_NOT_KNOWN");
        assertThat(get("/api/v1/triage/" + id, elsewhere).getStatusCode()).as("another organisation")
                .isEqualTo(HttpStatus.NOT_FOUND);

        facilities.apply(new FacilityReference(bole, org, null, "BOLE", "Selam Bole", "HOSPITAL", "INACTIVE", ADDIS),
                Instant.parse("2026-12-05T00:00:00Z"));
        assertThat(code(post("/api/v1/triage", nurse, triage(patient, "GREEN", "x")))).isEqualTo("FACILITY_INACTIVE");
        assertThat(data(get("/api/v1/triage?patientId=" + patient, nurse))).as("its records stay readable").hasSize(1);
    }
}
