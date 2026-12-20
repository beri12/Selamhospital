package health.selam.hms.clinical;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import health.selam.hms.clinical.access.AttendanceConsumer;
import health.selam.hms.clinical.access.StayConsumer;
import health.selam.hms.common.outbox.OutboxPublisher;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;

/** The third check: care relationship, and break-glass for everyone else. */
class CareAccessIT extends ClinicalIT {

    static final String[] DOCTOR = {"triage.record", "encounter.document", "encounter.sign", "order.place"};

    @Autowired AttendanceConsumer attendance;
    @Autowired StayConsumer stays;

    String dawit;     // saw the patient
    String hanna;     // another doctor at Bole, never involved
    String director;  // reviews emergency access
    UUID hannaId;

    @BeforeEach
    void people() {
        CLOCK.set(NOW);
        dawit = token(UUID.randomUUID(), "Dr Dawit Alemu", bole, List.of(bole), "DOCTOR", DOCTOR);
        hannaId = UUID.randomUUID();
        hanna = token(hannaId, "Dr Hanna Girma", bole, List.of(bole), "DOCTOR", DOCTOR);
        director = token(UUID.randomUUID(), "Dr Selam Tesfaye", bole, List.of(bole), "MEDICAL_DIRECTOR",
                "encounter.document", "encounter.sign", "access.review");
    }

    @Test
    @DisplayName("While the patient attends, the clinic's clinicians are the care team; afterwards only those involved")
    void careTeam() throws Exception {
        UUID patient = PATIENTS.patient("ACTIVE", 44);
        UUID ticket = UUID.randomUUID();
        ticket(ticket, patient, "WAITING");
        assertThat(status(patient, hanna).get("relationship").asText()).isEqualTo("ATTENDING");
        String id = data(post("/api/v1/encounters", dawit, Map.of("patientId", patient.toString(),
                "ticketId", ticket.toString()))).get("id").asText();
        assertThat(get("/api/v1/encounters/" + id, hanna).getStatusCode()).isEqualTo(HttpStatus.OK);

        // Seen and gone home; half a day later the clinic is no longer the team.
        ticket(ticket, patient, "SERVED");
        jdbc.update("UPDATE patient_attendance SET updated_at = ? WHERE ticket_id = ?",
                Timestamp.from(NOW.minus(Duration.ofHours(13))), ticket);
        assertThat(status(patient, hanna).get("relationship").isNull()).isTrue();
        assertThat(code(get("/api/v1/encounters?patientId=" + patient, hanna))).isEqualTo("CARE_RELATIONSHIP_REQUIRED");
        assertThat(code(get("/api/v1/encounters/" + id, hanna))).isEqualTo("CARE_RELATIONSHIP_REQUIRED");
        assertThat(code(post("/api/v1/encounters", hanna, Map.of("patientId", patient.toString()))))
                .as("a consultation cannot be started to read the record").isEqualTo("CARE_RELATIONSHIP_REQUIRED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM outbox_event WHERE payload::text LIKE "
                + "'%CARE_RELATIONSHIP_REFUSED%' AND payload::text LIKE '%" + patient + "%'", Integer.class))
                .as("the refusal is audited").isPositive();

        // The doctor who saw them keeps access for thirty days.
        assertThat(status(patient, dawit).get("relationship").asText()).isEqualTo("CLINICIAN");
        assertThat(data(get("/api/v1/encounters?patientId=" + patient, dawit))).hasSize(1);
        CLOCK.advance(Duration.ofDays(31));
        data(post("/api/v1/encounters/" + id + "/cancel", dawit, Map.of("reason", "Opened for the wrong visit")));
        CLOCK.set(NOW.plus(Duration.ofDays(31)));
        assertThat(code(get("/api/v1/encounters?patientId=" + patient, dawit)))
                .as("a month after, a closed consultation is no longer a relationship")
                .isEqualTo("CARE_RELATIONSHIP_REQUIRED");
    }

    @Test
    @DisplayName("Break-glass: a reason, sixty minutes, every read audited, an event without the reason, and one review")
    void breakGlass() throws Exception {
        UUID patient = PATIENTS.patient("ACTIVE", 61);
        UUID ticket = UUID.randomUUID();
        ticket(ticket, patient, "IN_ROOM");
        String id = data(post("/api/v1/encounters", dawit, Map.of("patientId", patient.toString(),
                "ticketId", ticket.toString()))).get("id").asText();
        ticket(ticket, patient, "ABANDONED");
        jdbc.update("UPDATE patient_attendance SET updated_at = ? WHERE ticket_id = ?",
                Timestamp.from(NOW.minus(Duration.ofDays(1))), ticket);
        String path = "/api/v1/care-access/patients/" + patient + "/break-glass";

        assertThat(post(path, hanna, Map.of("reason", "urgent")).getStatusCode())
                .as("the reason must say something").isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(code(post(path, dawit, Map.of("reason", "Brought back unconscious, need history"))))
                .isEqualTo("IN_CARE_TEAM");
        String reason = "Brought to emergency unconscious, needs allergy and medication history";
        JsonNode grant = data(post(path, hanna, Map.of("reason", reason)));
        assertThat(Instant.parse(grant.get("expiresAt").asText())).isEqualTo(NOW.plus(Duration.ofMinutes(60)));
        assertThat(code(post(path, hanna, Map.of("reason", reason)))).isEqualTo("BREAK_GLASS_OPEN");
        assertThat(status(patient, hanna).get("breakGlassUntil").asText()).isNotBlank();

        assertThat(get("/api/v1/encounters/" + id, hanna).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM outbox_event WHERE payload::text LIKE '%BREAK_GLASS_READ%' "
                + "AND payload->>'breakGlass' = 'true' AND payload::text LIKE '%" + patient + "%'", Integer.class))
                .as("the read is audited as break-glass").isPositive();
        String event = jdbc.queryForObject("SELECT payload::text FROM outbox_event WHERE event_type = 'BreakGlassOpened' "
                + "AND aggregate_id = ?", String.class, UUID.fromString(grant.get("id").asText()));
        assertThat(event).contains(patient.toString(), "Dr Hanna Girma").doesNotContain("unconscious");

        CLOCK.advance(Duration.ofMinutes(61));
        assertThat(code(get("/api/v1/encounters/" + id, hanna))).as("closed after an hour")
                .isEqualTo("CARE_RELATIONSHIP_REQUIRED");

        // Review by a medical director, never by the one who opened it.
        assertThat(get("/api/v1/care-access/break-glass", hanna).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        JsonNode waiting = data(get("/api/v1/care-access/break-glass", director));
        assertThat(waiting).anySatisfy(g -> assertThat(g.get("id").asText()).isEqualTo(grant.get("id").asText()));
        String review = "/api/v1/care-access/break-glass/" + grant.get("id").asText() + "/review";
        assertThat(code(post(review, director, Map.of("outcome", "INAPPROPRIATE"))))
                .isEqualTo("REVIEW_NOTE_REQUIRED");
        JsonNode reviewed = data(post(review, director, Map.of("outcome", "APPROPRIATE", "note", "Emergency, justified")));
        assertThat(reviewed.get("reviewedByName").asText()).isEqualTo("Dr Selam Tesfaye");
        assertThat(code(post(review, director, Map.of("outcome", "APPROPRIATE")))).isEqualTo("ALREADY_REVIEWED");
        assertThat(data(get("/api/v1/care-access/break-glass", director)))
                .noneSatisfy(g -> assertThat(g.get("id").asText()).isEqualTo(grant.get("id").asText()));

        String selfReview = token(hannaId, "Dr Hanna Girma", bole, List.of(bole), "MEDICAL_DIRECTOR",
                "encounter.document", "access.review");
        UUID other = PATIENTS.patient("ACTIVE", 30);
        JsonNode own = data(post("/api/v1/care-access/patients/" + other + "/break-glass", hanna, Map.of("reason", reason)));
        assertThat(code(post("/api/v1/care-access/break-glass/" + own.get("id").asText() + "/review", selfReview,
                Map.of("outcome", "APPROPRIATE")))).isEqualTo("OWN_ACCESS");

        UUID grantId = UUID.fromString(grant.get("id").asText());
        assertThatThrownBy(() -> jdbc.update("DELETE FROM break_glass_grants WHERE id = ?", grantId))
                .hasMessageContaining("kept as written");
        assertThatThrownBy(() -> jdbc.update("UPDATE break_glass_grants SET reason = 'changed afterwards, quietly' "
                + "WHERE id = ?", grantId)).hasMessageContaining("kept as written");
    }

    @Test
    @DisplayName("Queue tickets arrive from the appointment service; an unknown status is refused")
    void attendanceEvents() throws Exception {
        UUID patient = PATIENTS.patient("ACTIVE", 25);
        UUID ticket = UUID.randomUUID();
        assertThat(status(patient, hanna).get("relationship").isNull()).isTrue();
        ticket(ticket, patient, "CALLED");
        assertThat(status(patient, hanna).get("relationship").asText()).isEqualTo("ATTENDING");
        ticket(ticket, patient, "WAITING", CLOCK.instant().minusSeconds(60));
        assertThat(jdbc.queryForObject("SELECT status FROM patient_attendance WHERE ticket_id = ?", String.class, ticket))
                .as("a late, older event changes nothing").isEqualTo("CALLED");
        assertThatThrownBy(() -> ticket(ticket, patient, "LOST")).hasMessageContaining("not one this service knows");
    }

    @Test
    @DisplayName("An admitted patient is under the ward team; twelve hours after discharge, no longer")
    void inpatientStays() throws Exception {
        UUID patient = PATIENTS.patient("ACTIVE", 61);
        UUID admission = UUID.randomUUID();
        assertThat(status(patient, hanna).get("relationship").isNull()).isTrue();
        stay(admission, patient, "PatientAdmitted", CLOCK.instant().minus(java.time.Duration.ofDays(5)));
        assertThat(status(patient, hanna).get("relationship").asText()).isEqualTo("ADMITTED");
        stay(admission, patient, "PatientDischarged", CLOCK.instant().minus(java.time.Duration.ofHours(13)));
        stay(admission, patient, "PatientTransferred", CLOCK.instant().minus(java.time.Duration.ofHours(14)));
        assertThat(jdbc.queryForObject("SELECT status FROM patient_stays WHERE admission_id = ?", String.class,
                admission)).as("a late transfer does not reopen the stay").isEqualTo("DISCHARGED");
        assertThat(status(patient, hanna).get("relationship").isNull()).isTrue();
    }

    private void stay(UUID admission, UUID patient, String type, Instant at) throws Exception {
        Map<String, Object> payload = Map.of("admissionId", admission.toString(), "organizationId", org.toString(),
                "facilityId", bole.toString(), "patientId", patient.toString());
        ConsumerRecord<String, String> r = new ConsumerRecord<>("selam.admission", 0, 0, admission.toString(),
                json.writeValueAsString(payload));
        r.headers().add(OutboxPublisher.EVENT_TYPE, type.getBytes(StandardCharsets.UTF_8));
        r.headers().add(OutboxPublisher.EVENT_VERSION, "1".getBytes(StandardCharsets.UTF_8));
        r.headers().add(OutboxPublisher.OCCURRED_AT, at.toString().getBytes(StandardCharsets.UTF_8));
        stays.onAdmission(r);
    }

    private JsonNode status(UUID patient, String token) {
        return data(get("/api/v1/care-access/patients/" + patient, token));
    }

    private void ticket(UUID ticket, UUID patient, String status) throws Exception {
        ticket(ticket, patient, status, CLOCK.instant());
    }

    private void ticket(UUID ticket, UUID patient, String status, Instant at) throws Exception {
        Map<String, Object> payload = Map.of("ticketId", ticket.toString(), "organizationId", org.toString(),
                "facilityId", bole.toString(), "departmentId", UUID.randomUUID().toString(),
                "patientId", patient.toString(), "number", "A-014", "status", status);
        ConsumerRecord<String, String> r = new ConsumerRecord<>("selam.queue", 0, 0, ticket.toString(),
                json.writeValueAsString(payload));
        r.headers().add(OutboxPublisher.EVENT_TYPE, "QueueTicketCalled".getBytes(StandardCharsets.UTF_8));
        r.headers().add(OutboxPublisher.EVENT_VERSION, "1".getBytes(StandardCharsets.UTF_8));
        r.headers().add(OutboxPublisher.OCCURRED_AT, at.toString().getBytes(StandardCharsets.UTF_8));
        attendance.onTicket(r);
    }
}
