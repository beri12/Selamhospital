package health.selam.hms.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

class MessageFlowIT extends NotificationIT {

    static final String PATH = "/api/v1/messages/conversations";

    @Test
    @DisplayName("Two people share one conversation; unread counts, reading and read receipts follow")
    void direct() {
        UUID patient = PATIENTS.patient("ACTIVE", "F", 40);
        JsonNode c = start(doctor, Map.of("participantIds", List.of(nurse.id()), "body", " Please recheck the potassium. ",
                "patientId", patient));
        String id = c.get("id").asText();
        assertThat(c.get("direct").asBoolean()).isTrue();
        assertThat(c.get("unread").asInt()).as("one's own message is not unread").isZero();

        JsonNode inbox = data(get(PATH, nurse.token())).get(0);
        assertThat(inbox.get("unread").asInt()).isEqualTo(1);
        assertThat(inbox.get("lastMessage").get("body").asText()).isEqualTo("Please recheck the potassium.");
        assertThat(inbox.get("lastMessage").get("patientId").asText()).isEqualTo(patient.toString());

        JsonNode back = start(nurse, Map.of("participantIds", List.of(doctor.id()), "body", "Doing it now."));
        assertThat(back.get("id").asText()).as("the same conversation from the other side").isEqualTo(id);
        assertThat(back.get("unread").asInt()).as("answering does not mark the other message read").isEqualTo(1);
        data(post(PATH + "/" + id + "/read", nurse.token(), Map.of("upTo", 999)));
        data(post(PATH + "/" + id + "/read", nurse.token(), Map.of("upTo", 0)));
        assertThat(data(get(PATH + "/" + id, nurse.token())).get("unread").asInt()).isZero();
        for (JsonNode p : data(get(PATH + "/" + id, doctor.token())).get("participants")) {
            assertThat(p.get("lastReadSeq").asInt()).as(p.get("fullName").asText())
                    .isEqualTo(p.get("fullName").asText().equals(nurse.name()) ? 2 : 0);
        }
        assertThat(data(get(PATH + "/" + id + "/messages?after=1", doctor.token()))).hasSize(1);
        assertThat(data(get(PATH + "/" + id + "/messages?before=2", doctor.token())).get(0).get("seq").asInt()).isEqualTo(1);

        assertThat(jdbc.queryForList("SELECT payload::text FROM outbox_event WHERE organization_id = ?", String.class, org))
                .as("audited, without what was written").isNotEmpty().noneMatch(s -> s.contains("potassium"));
        assertThatThrownBy(() -> jdbc.update("UPDATE messages SET body = 'x' WHERE conversation_id = ?::uuid", id))
                .hasMessageContaining("kept as written");
    }

    @Test
    @DisplayName("Nobody outside a conversation can see it, and only staff of the branch can be written to")
    void refusals() {
        String id = start(doctor, Map.of("participantIds", List.of(nurse.id(), cashier.id()), "subject", "Bed 4 discharge",
                "body", "Bill ready?")).get("id").asText();
        assertThat(data(get(PATH, nurse2.token()))).isEmpty();
        assertThat(code(get(PATH + "/" + id, nurse2.token()))).isEqualTo("CONVERSATION_NOT_FOUND");
        assertThat(code(get(PATH + "/" + id + "/messages", nurse2.token()))).isEqualTo("CONVERSATION_NOT_FOUND");
        assertThat(code(post(PATH + "/" + id + "/messages", nurse2.token(), Map.of("body", "Hi")))).isEqualTo("CONVERSATION_NOT_FOUND");
        assertThat(code(post(PATH + "/" + id + "/read", nurse2.token(), Map.of("upTo", 1)))).isEqualTo("CONVERSATION_NOT_FOUND");

        assertThat(code(post(PATH, doctor.token(), Map.of("participantIds", List.of(piassaNurse.id()), "body", "Hi"))))
                .isEqualTo("NOT_A_COLLEAGUE");
        assertThat(code(post(PATH, doctor.token(), Map.of("participantIds", List.of(doctor.id()), "body", "Hi")))).isEqualTo("NO_RECIPIENT");
        assertThat(code(post(PATH, doctor.token(), Map.of("participantIds", List.of(nurse.id(), cashier.id()), "body", "Hi"))))
                .isEqualTo("SUBJECT_REQUIRED");
        assertThat(post(PATH, doctor.token(), Map.of("participantIds", List.of(nurse.id()), "body", " ")).getStatusCode().value()).isEqualTo(400);
        assertThat(post(PATH, doctor.token(), Map.of("participantIds", List.of(nurse.id()), "body", "This one",
                "patientId", PATIENTS.atAnotherBranch())).getStatusCode().value()).as("a patient the sender may not open").isEqualTo(403);
        assertThat(data(get(PATH, nurse.token()))).as("nothing was sent").hasSize(1);
        assertThat(get(PATH, token(UUID.randomUUID(), "A Patient", bole, "PATIENT")).getStatusCode().value()).isEqualTo(403);
        assertThat(get(PATH, null).getStatusCode().value()).isEqualTo(401);

        String direct = start(doctor, Map.of("participantIds", List.of(cashier.id()), "body", "Thanks")).get("id").asText();
        suspend(cashier, "CASHIER");
        assertThat(code(post(PATH + "/" + direct + "/messages", doctor.token(), Map.of("body", "Still there?")))).isEqualTo("RECIPIENT_LEFT");
        data(post(PATH + "/" + id + "/messages", doctor.token(), Map.of("body", "The nurse still reads this")));
        List<String> names = new ArrayList<>();
        data(get("/api/v1/colleagues", doctor.token())).forEach(n -> names.add(n.get("fullName").asText()));
        assertThat(names).containsExactly(nurse.name(), nurse2.name());
    }

    @Test
    @DisplayName("Messages sent at the same moment are all kept, numbered without gaps; first contact makes one conversation")
    void together() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(6);
        try {
            List<Callable<ResponseEntity<String>>> sends = IntStream.range(0, 12).<Callable<ResponseEntity<String>>>mapToObj(i -> () ->
                    post(PATH, (i % 2 == 0 ? doctor : nurse).token(), Map.of("participantIds",
                            List.of((i % 2 == 0 ? nurse : doctor).id()), "body", "Message " + i))).toList();
            for (var f : pool.invokeAll(sends)) {
                assertThat(f.get().getStatusCode().value()).as(f.get().getBody()).isEqualTo(201);
            }
        } finally {
            pool.shutdown();
        }
        JsonNode all = data(get(PATH, doctor.token()));
        assertThat(all).hasSize(1);
        assertThat(all.get(0).get("unread").asInt()).isEqualTo(6);
        JsonNode messages = data(get(PATH + "/" + all.get(0).get("id").asText() + "/messages", doctor.token()));
        assertThat(messages).hasSize(12);
        for (int i = 0; i < 12; i++) {
            assertThat(messages.get(i).get("seq").asInt()).isEqualTo(i + 1);
        }
    }

    @Test
    @DisplayName("Someone whose staff event has not arrived is known from their own token, and an event replaces that")
    void newcomer() {
        UUID id = UUID.randomUUID();
        String token = token(id, "Lemlem Tadesse", bole, "PATHOLOGIST");
        assertThat(data(get(PATH, token))).isEmpty();
        start(doctor, Map.of("participantIds", List.of(id), "body", "Welcome"));
        assertThat(data(get(PATH, token))).hasSize(1);
        suspend(new Person(id, "Lemlem Tadesse", token), "PATHOLOGIST");
        assertThat(code(post(PATH, doctor.token(), Map.of("participantIds", List.of(id), "body", "Hi")))).isEqualTo("NOT_A_COLLEAGUE");
    }

    private JsonNode start(Person by, Map<String, Object> body) {
        return data(post(PATH, by.token(), body));
    }
}
