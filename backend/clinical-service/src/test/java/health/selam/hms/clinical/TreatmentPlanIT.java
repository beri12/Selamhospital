package health.selam.hms.clinical;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

class TreatmentPlanIT extends ClinicalIT {

    static final String PLANS = "/api/v1/treatment-plans";
    String abebe;
    String sara;
    String meron;
    UUID patient;

    @BeforeEach
    void team() {
        abebe = token(UUID.randomUUID(), "Abebe Kebede", bole, List.of(bole), "DOCTOR", "encounter.document", "encounter.sign");
        sara = token(UUID.randomUUID(), "Sara Haile", bole, List.of(bole), "DOCTOR", "encounter.document", "encounter.sign");
        meron = token(UUID.randomUUID(), "Meron Tadesse", bole, List.of(bole), "NURSE", "encounter.document");
        patient = attending(PATIENTS.patient("ACTIVE", 52), bole);
    }

    Map<String, Object> plan(String problem, String reviewOn) {
        Map<String, Object> m = new HashMap<>();
        m.put("patientId", patient);
        m.put("problem", problem);
        m.put("reviewOn", reviewOn);
        m.put("goals", List.of(Map.of("description", "Blood pressure below 140/90", "targetOn", "2027-03-01")));
        m.put("steps", List.of(
                Map.of("kind", "MONITORING", "description", "Check blood pressure", "howOften", "Weekly", "byWhom", "NURSE"),
                Map.of("kind", "EDUCATION", "description", "Low-salt diet", "byWhom", "PATIENT")));
        return m;
    }

    JsonNode started() {
        return data(post(PLANS, abebe, plan("Hypertension", "2027-02-01")));
    }

    static String url(JsonNode plan, String rest) {
        return PLANS + "/" + plan.get("id").asText() + rest;
    }

    static String item(JsonNode plan, String list, int i) {
        return "/" + list + "/" + plan.get(list).get(i).get("id").asText() + "/settle";
    }

    @Test
    @DisplayName("Doctors write the plan, nurses report on it, the lead reviews and closes it")
    void life() {
        JsonNode p = started();
        assertThat(p.get("leadName").asText()).isEqualTo("Abebe Kebede");

        // The nurse reports and finishes a step, and changes nothing else.
        data(post(url(p, "/progress"), meron, Map.of("note", "BP 150/95, taking tablets")));
        data(post(url(p, item(p, "steps", 1)), meron, Map.of("result", "DONE")));
        assertThat(post(url(p, item(p, "steps", 0)), meron, Map.of("result", "STOPPED", "note", "x")).getStatusCode().value()).isEqualTo(403);
        assertThat(post(url(p, item(p, "goals", 0)), meron, Map.of("result", "MET")).getStatusCode().value()).isEqualTo(403);
        assertThat(post(PLANS, meron, plan("Asthma", "2027-02-01")).getStatusCode().value()).isEqualTo(403);
        assertThat(code(post(url(p, item(p, "steps", 1)), abebe, Map.of("result", "DONE")))).isEqualTo("ALREADY_SETTLED");

        // Any doctor of the team changes it, with a reason where something is given up.
        data(post(url(p, "/steps"), sara, Map.of("kind", "REFERRAL", "description", "Eye examination", "byWhom", "DOCTOR")));
        assertThat(code(post(url(p, item(p, "steps", 0)), sara, Map.of("result", "STOPPED")))).isEqualTo("REASON_REQUIRED");
        assertThat(data(post(url(p, "/review"), sara, Map.of("note", "Improving", "nextReviewOn", "2027-03-01")))
                .get("reviewOn").asText()).isEqualTo("2027-03-01");
        assertThat(data(get(PLANS + "/mine", abebe))).hasSize(1);
        assertThat(data(get(PLANS + "/mine", sara))).isEmpty();

        // Closing is the lead's, once every goal has an answer.
        Map<String, Object> done = Map.of("result", "COMPLETED", "outcome", "Controlled on one tablet");
        assertThat(post(url(p, "/close"), sara, done).getStatusCode().value()).isEqualTo(403);
        data(post(url(p, "/take-over"), sara, Map.of("note", "Dr Abebe is on leave")));
        assertThat(code(post(url(p, "/close"), sara, done))).isEqualTo("GOALS_OPEN");
        data(post(url(p, item(p, "goals", 0)), sara, Map.of("result", "MET", "note", "132/84")));
        JsonNode closed = data(post(url(p, "/close"), sara, done));
        assertThat(closed.get("status").asText()).isEqualTo("COMPLETED");
        assertThat(closed.get("entries").findValuesAsText("action")).containsExactly("COMPLETED", "GOAL_MET",
                "TAKEN_OVER", "REVIEWED", "STEP_ADDED", "STEP_DONE", "PROGRESS", "STARTED");
        assertThat(code(post(url(p, "/progress"), meron, Map.of("note", "late")))).isEqualTo("PLAN_CLOSED");
        JsonNode listed = data(get(PLANS + "?patientId=" + patient, meron)).get(0);
        assertThat(listed.get("goalsMet").asInt()).isEqualTo(1);
        // The same problem can be planned for again.
        started();
    }

    @Test
    @DisplayName("Outside the care team only the lead opens an active plan; other branches never see it")
    void access() {
        JsonNode p = started();
        jdbc.update("UPDATE patient_attendance SET status = 'SERVED', updated_at = now() - interval '40 years' WHERE patient_id = ?", patient);
        assertThat(code(get(url(p, ""), sara))).isEqualTo("CARE_RELATIONSHIP_REQUIRED");
        assertThat(code(get(PLANS + "?patientId=" + patient, abebe))).isEqualTo("CARE_RELATIONSHIP_REQUIRED");
        assertThat(code(post(url(p, "/take-over"), sara, Map.of("note", "x")))).isEqualTo("CARE_RELATIONSHIP_REQUIRED");
        data(get(url(p, ""), abebe));
        data(post(url(p, "/close"), abebe, Map.of("result", "STOPPED", "outcome", "Moved to another town")));
        assertThat(code(get(url(p, ""), abebe))).isEqualTo("CARE_RELATIONSHIP_REQUIRED");

        String tsion = token(UUID.randomUUID(), "Tsion", piassa, List.of(piassa), "DOCTOR", "encounter.document", "encounter.sign");
        assertThat(code(get(url(p, ""), tsion))).isEqualTo("PLAN_NOT_FOUND");
        assertThat(get(url(p, ""), desk).getStatusCode().value()).isEqualTo(403);
    }

    @Test
    @DisplayName("Refuses a bad review date, an empty plan, another patient's consultation, and a second plan for one problem")
    void refusals() {
        // 23:10 on the 4th in UTC is already the 5th in Addis Ababa.
        CLOCK.set(NOW.plus(Duration.ofHours(18)));
        assertThat(code(post(PLANS, abebe, plan("Hypertension", "2027-01-04")))).isEqualTo("REVIEW_IN_THE_PAST");
        assertThat(code(post(PLANS, abebe, plan("Hypertension", "2028-02-01")))).isEqualTo("REVIEW_TOO_FAR");
        Map<String, Object> empty = plan("Hypertension", "2027-02-01");
        empty.put("goals", List.of());
        assertThat(post(PLANS, abebe, empty).getStatusCode().value()).isEqualTo(400);
        Map<String, Object> other = plan("Hypertension", "2027-02-01");
        other.put("encounterId", UUID.randomUUID());
        assertThat(code(post(PLANS, abebe, other))).isEqualTo("ENCOUNTER_MISMATCH");

        List<ResponseEntity<String>> both = IntStream.range(0, 2)
                .mapToObj(i -> CompletableFuture.supplyAsync(() -> post(PLANS, i == 0 ? abebe : sara,
                        plan(i == 0 ? "Hypertension" : "HYPERTENSION", "2027-02-01"))))
                .toList().stream().map(CompletableFuture::join).toList();
        assertThat(both.stream().map(r -> r.getStatusCode().value())).containsExactlyInAnyOrder(201, 409);
        assertThat(both.stream().map(this::code)).contains("PLAN_EXISTS");
    }

    @Test
    @DisplayName("The database keeps plans as written, and events carry no clinical text")
    void kept() {
        JsonNode p = started();
        UUID id = UUID.fromString(p.get("id").asText());
        assertThatThrownBy(() -> jdbc.update("UPDATE plan_entries SET note = 'x' WHERE plan_id = ?", id)).hasMessageContaining("kept as written");
        assertThatThrownBy(() -> jdbc.update("UPDATE plan_goals SET description = 'x' WHERE plan_id = ?", id)).hasMessageContaining("kept as written");
        assertThatThrownBy(() -> jdbc.update("UPDATE treatment_plans SET problem = 'x' WHERE id = ?", id)).hasMessageContaining("keeps its patient");
        for (String table : List.of("plan_entries", "plan_goals", "plan_steps")) {
            assertThatThrownBy(() -> jdbc.update("DELETE FROM " + table + " WHERE plan_id = ?", id)).hasMessageContaining("nothing in them is deleted");
        }
        data(post(url(p, "/close"), abebe, Map.of("result", "STOPPED", "outcome", "Patient declined")));
        assertThatThrownBy(() -> jdbc.update("UPDATE treatment_plans SET lead_name = 'x' WHERE id = ?", id)).hasMessageContaining("closed");
        assertThatThrownBy(() -> jdbc.update("UPDATE plan_steps SET status = 'DONE', settled_at = now() WHERE plan_id = ?", id)).hasMessageContaining("closed");
        String events = String.join(" ", jdbc.queryForList("SELECT payload::text FROM outbox_event WHERE aggregate_id::text = ?", String.class, id.toString()));
        assertThat(events).contains("planId").doesNotContain("Hypertension").doesNotContain("declined");
    }
}
