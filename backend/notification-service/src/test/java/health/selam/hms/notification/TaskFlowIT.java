package health.selam.hms.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

class TaskFlowIT extends NotificationIT {

    static final String PATH = "/api/v1/tasks";

    @Test
    @DisplayName("A task for a role: one of two nurses gets it, hands it over, and the other finishes it")
    void team() throws Exception {
        UUID patient = PATIENTS.patient("ACTIVE", "M", 61);
        JsonNode t = data(post(PATH, doctor.token(), Map.of("title", "Repeat blood pressure", "priority", "URGENT",
                "dueAt", "2027-01-04T09:00", "assigneeRole", "NURSE", "patientId", patient)));
        String id = t.get("id").asText();
        assertThat(t.get("dueAt").asText()).as("nine o'clock in Addis Ababa").isEqualTo("2027-01-04T06:00:00Z");
        assertThat(list("team", nurse)).containsExactly("Repeat blood pressure");
        assertThat(list("team", cashier)).isEmpty();
        assertThat(list("team", piassaNurse)).as("another branch's nurse").isEmpty();
        assertThat(list("sent", doctor)).hasSize(1);
        assertThat(code(act(nurse, id, "complete", Map.of()))).isEqualTo("TASK_NOT_TAKEN");

        ExecutorService pool = Executors.newFixedThreadPool(2);
        List<Integer> answers = new ArrayList<>();
        try {
            for (var f : pool.invokeAll(List.<Callable<ResponseEntity<String>>>of(
                    () -> act(nurse, id, "take", Map.of()), () -> act(nurse2, id, "take", Map.of())))) {
                answers.add(f.get().getStatusCode().value());
            }
        } finally {
            pool.shutdown();
        }
        assertThat(answers).containsExactlyInAnyOrder(200, 409);
        Person has = answers.get(0) == 200 ? nurse : nurse2;
        Person other = has == nurse ? nurse2 : nurse;
        assertThat(list("mine", has)).hasSize(1);
        assertThat(list("team", other)).isEmpty();

        assertThat(act(other, id, "complete", Map.of()).getStatusCode().value()).isEqualTo(403);
        assertThat(act(doctor, id, "complete", Map.of()).getStatusCode().value()).as("the author does not finish it").isEqualTo(403);
        assertThat(code(act(has, id, "assign", Map.of("assigneeId", other.id())))).isEqualTo("REASON_REQUIRED");
        data(act(has, id, "assign", Map.of("assigneeId", other.id(), "note", "End of my shift")));
        CLOCK.advance(Duration.ofMinutes(20));
        JsonNode done = data(act(other, id, "complete", Map.of("note", "130/85")));
        assertThat(done.get("status").asText()).isEqualTo("DONE");
        assertThat(code(act(other, id, "complete", Map.of()))).isEqualTo("TASK_CLOSED");
        assertThat(code(act(doctor, id, "cancel", Map.of("reason", "Too late")))).isEqualTo("TASK_CLOSED");
        assertThat(list("finished", doctor)).hasSize(1);
        assertThat(list("sent", doctor)).isEmpty();

        List<String> history = new ArrayList<>();
        data(get(PATH + "/" + id, doctor.token())).get("history").forEach(h -> history.add(h.get("action").asText()));
        assertThat(history).containsExactly("CREATED", "TAKEN", "REASSIGNED", "DONE");
        assertThatThrownBy(() -> jdbc.update("UPDATE tasks SET close_note = 'x' WHERE id = ?::uuid", id)).hasMessageContaining("kept as written");
        assertThatThrownBy(() -> jdbc.update("DELETE FROM task_events WHERE task_id = ?::uuid", id)).hasMessageContaining("kept as written");
    }

    @Test
    @DisplayName("Who may see, cancel and give a task, and what a task must say")
    void refusals() {
        String id = data(post(PATH, doctor.token(), Map.of("title", "Call the family", "priority", "ROUTINE",
                "assigneeId", nurse.id()))).get("id").asText();
        assertThat(code(get(PATH + "/" + id, nurse2.token()))).as("someone else's task").isEqualTo("TASK_NOT_FOUND");
        assertThat(code(act(nurse2, id, "take", Map.of()))).isEqualTo("TASK_NOT_FOUND");
        assertThat(code(act(piassaNurse, id, "complete", Map.of()))).isEqualTo("TASK_NOT_FOUND");
        assertThat(act(nurse, id, "cancel", Map.of("reason", "No time")).getStatusCode().value()).isEqualTo(403);
        assertThat(code(act(doctor, id, "assign", Map.of("assigneeId", nurse.id())))).isEqualTo("SAME_ASSIGNEE");
        assertThat(act(doctor, id, "cancel", Map.of("reason", " ")).getStatusCode().value()).isEqualTo(400);
        assertThat(data(act(doctor, id, "cancel", Map.of("reason", "They came in"))).get("status").asText()).isEqualTo("CANCELLED");

        assertThat(code(create(Map.of("title", "x", "priority", "ROUTINE")))).isEqualTo("ASSIGNEE_REQUIRED");
        assertThat(code(create(Map.of("title", "x", "priority", "ROUTINE", "assigneeId", nurse.id(), "assigneeRole", "NURSE")))).isEqualTo("ASSIGNEE_REQUIRED");
        assertThat(code(create(Map.of("title", "x", "priority", "ROUTINE", "assigneeId", piassaNurse.id())))).isEqualTo("NOT_A_COLLEAGUE");
        assertThat(code(create(Map.of("title", "x", "priority", "ROUTINE", "assigneeRole", "PATHOLOGIST")))).isEqualTo("NOBODY_IN_ROLE");
        assertThat(code(create(Map.of("title", "x", "priority", "ROUTINE", "assigneeRole", "NURSE", "dueAt", "2027-01-04T08:00"))))
                .as("08:10 in Addis Ababa now").isEqualTo("DUE_IN_THE_PAST");
        assertThat(create(Map.of("title", "x", "priority", "SOON", "assigneeRole", "NURSE")).getStatusCode().value()).isEqualTo(400);
        assertThat(code(get(PATH + "?view=all", doctor.token()))).isEqualTo("UNKNOWN_VIEW");
    }

    private ResponseEntity<String> create(Map<String, Object> body) {
        return post(PATH, doctor.token(), body);
    }

    private ResponseEntity<String> act(Person by, String id, String action, Map<String, Object> body) {
        return post(PATH + "/" + id + "/" + action, by.token(), body);
    }

    private List<String> list(String view, Person who) {
        List<String> titles = new ArrayList<>();
        data(get(PATH + "?view=" + view, who.token())).forEach(t -> titles.add(t.get("title").asText()));
        return titles;
    }
}
