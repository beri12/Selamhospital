package health.selam.hms.laboratory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/** Taking specimens: who the patient is, all or none, labels, problems, and what the laboratory found. */
class CollectionIT extends LabIT {

    private UUID patient;

    @BeforeEach
    void patient() {
        defineTest("HB");
        defineTest("ESR");
        patient = PATIENTS.patientWithMrn("FEMALE", 34, bole, "BOLE-000009");
        PATIENTS.bornOn(patient, "1992-05-14");
    }

    private ResponseEntity<String> collect(UUID who, List<UUID> orders, Map<String, Object> identity) {
        return post("/api/v1/lab/collection", nurse, Map.of("patientId", who, "orderIds", orders, "identity", identity));
    }

    private static Map<String, Object> identity(String card, String born) {
        Map<String, Object> i = new HashMap<>(Map.of("nameConfirmed", true, "confirmedBy", "PATIENT"));
        i.put("cardNumber", card);
        i.put("dateOfBirth", born);
        return i;
    }

    private String status(UUID order) {
        return jdbc.queryForObject("SELECT status FROM lab_orders WHERE id = ?", String.class, order);
    }

    @Test
    @DisplayName("A scanned card alone, a name alone, or anything that does not match takes no specimen")
    void identityCheck() {
        UUID id = order(patient, "HB", "ROUTINE");
        String card = PATIENTS.card(patient);
        UUID other = PATIENTS.patient("ACTIVE", "FEMALE", 34);

        Map<String, Object> cardOnly = identity(card, null);
        cardOnly.put("nameConfirmed", false);
        assertThat(code(collect(patient, List.of(id), cardOnly))).isEqualTo("IDENTITY_NAME_REQUIRED");
        assertThat(code(collect(patient, List.of(id), identity(" ", null)))).isEqualTo("IDENTITY_SECOND_CHECK_REQUIRED");
        assertThat(code(collect(patient, List.of(id), identity(PATIENTS.card(other), null)))).isEqualTo("IDENTITY_MISMATCH");
        assertThat(code(collect(patient, List.of(id), identity("SLM-NOBODY", null)))).isEqualTo("CARD_NOT_RECOGNISED");
        // One right answer does not excuse a wrong one.
        assertThat(code(collect(patient, List.of(id), identity(card, "1992-05-15")))).isEqualTo("IDENTITY_MISMATCH");
        Map<String, Object> relative = identity(card, null);
        relative.put("confirmedBy", "RELATIVE");
        assertThat(code(collect(patient, List.of(id), relative))).isEqualTo("IDENTITY_WITNESS_REQUIRED");
        // Another patient's record and card do not open this patient's order.
        assertThat(code(collect(other, List.of(id), identity(PATIENTS.card(other), null)))).isEqualTo("ANOTHER_PATIENTS_ORDER");
        assertThat(post("/api/v1/lab/collection", nurse, Map.of("patientId", patient, "orderIds", List.of(id)))
                .getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(status(id)).isEqualTo("AWAITING_COLLECTION");

        relative.put("confirmedByName", "Almaz, her mother");
        relative.put("dateOfBirth", "1992-05-14");
        data(collect(patient, List.of(id), relative));
        JsonNode sample = data(get("/api/v1/lab/orders/" + id, tech)).at("/samples/0");
        assertThat(sample.get("identityConfirmedBy").asText()).isEqualTo("RELATIVE");
        assertThat(sample.get("identityConfirmedByName").asText()).isEqualTo("Almaz, her mother");
        assertThat(sample.get("identityChecks").asText()).isEqualTo("CARD,DATE_OF_BIRTH");
        assertThatThrownBy(() -> jdbc.update("UPDATE lab_samples SET identity_checks = 'CARD' WHERE lab_order_id = ?", id))
                .hasMessageContaining("never rewritten");
    }

    @Test
    @DisplayName("Several specimens are collected together or not at all; the lists follow")
    void together() {
        UUID hb = order(patient, "HB", "ROUTINE");
        UUID esr = order(patient, "ESR", "STAT");
        JsonNode list = data(get("/api/v1/lab/collection", nurse));
        assertThat(list.get("waiting")).extracting(r -> r.get("id").asText()).containsExactly(esr.toString(), hb.toString());
        assertThat(get("/api/v1/lab/collection", doctor).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(data(get("/api/v1/lab/collection", piassaTech)).get("waiting")).isEmpty();

        UUID done = received(patient, "HB");
        assertThat(code(collect(patient, List.of(hb, esr, done), identity(null, "1992-05-14"))))
                .isEqualTo("NOT_AWAITING_COLLECTION");
        assertThat(status(hb)).isEqualTo("AWAITING_COLLECTION");

        JsonNode collected = data(collect(patient, List.of(hb, esr), identity(null, "1992-05-14")));
        assertThat(collected).hasSize(2);
        assertThat(collected.at("/0/barcode").asText()).isNotEqualTo(collected.at("/1/barcode").asText());
        list = data(get("/api/v1/lab/collection", nurse));
        assertThat(list.get("waiting")).isEmpty();
        assertThat(list.get("collected")).hasSize(2);
        assertThat(list.at("/collected/0/labelsPrinted").asInt()).isZero();
    }

    @Test
    @DisplayName("A label carries the patient and the specimen; a second one needs a reason and both are kept")
    void labels() {
        String sample = data(collect(order(patient, "HB", "URGENT"), nurse)).at("/0/sampleId").asText();
        JsonNode label = data(post("/api/v1/lab/labels", nurse, Map.of("sampleIds", List.of(sample)))).get(0);
        assertThat(label.get("patientName").asText()).isEqualTo("Hana Tesfaye Bekele");
        assertThat(label.get("dateOfBirth").asText()).isEqualTo("1992-05-14");
        assertThat(label.get("mrn").asText()).isEqualTo("BOLE-000009");
        assertThat(LabRules.barcodeValid(label.get("barcode").asText())).isTrue();
        assertThat(code(post("/api/v1/lab/labels", nurse, Map.of("sampleIds", List.of(sample)))))
                .isEqualTo("REPRINT_REASON_REQUIRED");
        assertThat(data(post("/api/v1/lab/labels", tech, Map.of("sampleIds", List.of(sample), "reason", "Smudged")))
                .at("/0/printNumber").asInt()).isEqualTo(2);
        assertThat(jdbc.queryForList("SELECT reason FROM lab_label_prints WHERE sample_id = ? ORDER BY print_number",
                String.class, UUID.fromString(sample))).containsExactly(null, "Smudged");
        assertThatThrownBy(() -> jdbc.update("DELETE FROM lab_label_prints")).hasMessageContaining("never changed");
        assertThat(code(post("/api/v1/lab/labels", piassaTech, Map.of("sampleIds", List.of(sample)))))
                .isEqualTo("SPECIMEN_NOT_FOUND");
    }

    @Test
    @DisplayName("A problem keeps the order waiting and reaches the doctor; a rejected specimen says why it is wanted again")
    void problemsAndCondition() {
        UUID id = order(patient, "HB", "ROUTINE");
        assertThat(code(post("/api/v1/lab/collection/problems", nurse, Map.of("orderIds", List.of(id), "reason", "OTHER"))))
                .isEqualTo("PROBLEM_NOTE_REQUIRED");
        assertThat(post("/api/v1/lab/collection/problems", nurse, Map.of("orderIds", List.of(id), "reason", "DECLINED",
                "note", "Will ask her husband")).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(status(id)).isEqualTo("AWAITING_COLLECTION");
        assertThat(data(get("/api/v1/lab/orders/" + id, doctor)).at("/collectionProblems/0/reason").asText())
                .isEqualTo("DECLINED");
        assertThat(data(get("/api/v1/lab/collection", nurse)).at("/waiting/0/problem/note").asText())
                .isEqualTo("Will ask her husband");

        String barcode = data(collect(id, nurse)).at("/0/barcode").asText();
        assertThat(code(post("/api/v1/lab/specimens/receive", tech, Map.of("barcode", barcode, "condition", "OTHER"))))
                .isEqualTo("CONDITION_NOTE_REQUIRED");
        assertThat(data(post("/api/v1/lab/specimens/receive", tech, Map.of("barcode", barcode, "condition", "HAEMOLYSED")))
                .at("/samples/0/condition").asText()).isEqualTo("HAEMOLYSED");
        data(post("/api/v1/lab/orders/" + id + "/reject-specimen", tech, Map.of("reason", "Haemolysed")));
        assertThat(data(get("/api/v1/lab/collection", nurse)).at("/waiting/0/rejectionReason").asText())
                .isEqualTo("Haemolysed");
    }
}
