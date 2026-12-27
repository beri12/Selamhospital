package health.selam.hms.laboratory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class LabFlowIT extends LabIT {

    @Test
    @DisplayName("The catalogue: pathologists keep it, ranges must make sense, changes are versioned and published")
    void catalogue() throws Exception {
        assertThat(post("/api/v1/lab/tests", nurse, haemoglobinTest("HB")).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        JsonNode t = defineTest("HB");
        assertThat(t.get("version").asLong()).isZero();
        assertThat(t.at("/analytes/0/ranges/0/label").asText()).isEqualTo("Female, 18 years and over");
        assertThat(t.at("/analytes/0/ranges/1/low").asText()).isEqualTo("13.5");
        assertThat(code(post("/api/v1/lab/tests", path, haemoglobinTest("HB")))).isEqualTo("LAB_TEST_CODE_TAKEN");

        // A doctor reads it to order from; a nurse can read it too.
        assertThat(data(get("/api/v1/lab/tests?activeOnly=true", doctor))).hasSize(1);

        Map<String, Object> overlapping = test("X1", "Overlap", List.of(analyte("K", "Potassium", "NUMERIC", "mmol/L", 1,
                List.of(range(null, 0, 18, "3.5", "5", null, null), range(null, 12, null, "3.5", "5.1", null, null)))));
        assertThat(code(post("/api/v1/lab/tests", path, overlapping))).isEqualTo("RANGES_OVERLAP");
        Map<String, Object> meeting = test("X2", "Meeting", List.of(analyte("K", "Potassium", "NUMERIC", "mmol/L", 1,
                List.of(range(null, 0, 18, "3.5", "5", null, null), range(null, 18, null, "3.5", "5.1", null, null)))));
        assertThat(post("/api/v1/lab/tests", path, meeting).getStatusCode()).isEqualTo(HttpStatus.CREATED);
        Map<String, Object> backwards = test("X3", "Backwards", List.of(analyte("K", "Potassium", "NUMERIC", "mmol/L",
                1, List.of(range(null, null, null, "3.5", "5", "4", null)))));
        assertThat(code(post("/api/v1/lab/tests", path, backwards))).isEqualTo("RANGE_ORDER");
        Map<String, Object> textRange = test("X4", "Text", List.of(analyte("G", "Gram stain", "TEXT", null, null,
                List.of(range(null, null, null, "1", "2", null, null)))));
        assertThat(code(post("/api/v1/lab/tests", path, textRange))).isEqualTo("RANGE_ON_TEXT");

        // Changing: from the version opened, keeping the code.
        Map<String, Object> change = haemoglobinTest("HB");
        change.put("name", "Haemoglobin, film");
        change.put("version", 0);
        assertThat(data(put("/api/v1/lab/tests/" + t.get("id").asText(), path, change)).get("version").asLong())
                .isEqualTo(1);
        assertThat(code(put("/api/v1/lab/tests/" + t.get("id").asText(), path2, change))).isEqualTo("LAB_TEST_CHANGED");
        change.put("code", "HB2");
        change.put("version", 1);
        assertThat(code(put("/api/v1/lab/tests/" + t.get("id").asText(), path, change))).isEqualTo("LAB_TEST_CODE_FIXED");

        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM outbox_event WHERE aggregate_type = 'lab-test' AND event_type = 'LabTestChanged'
                AND aggregate_id = ?""", Integer.class, UUID.fromString(t.get("id").asText()))).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT payload->>'name' FROM outbox_event WHERE aggregate_id = ? "
                + "ORDER BY occurred_at DESC LIMIT 1", String.class, UUID.fromString(t.get("id").asText())))
                .isEqualTo("Haemoglobin, film");
    }

    @Test
    @DisplayName("Order to release: collect with a barcode, receive by scan, enter, verify, the doctor reviews")
    void workflow() {
        defineTest("HB");
        UUID patient = PATIENTS.patient("ACTIVE", "FEMALE", 34);
        UUID id = order(patient, "HB", "ROUTINE");
        UUID stat = order(patient, "HB", "STAT");
        assertThat(data(get("/api/v1/lab/worklist?stage=collect", nurse))).extracting(r -> r.get("id").asText())
                .containsExactly(stat.toString(), id.toString());
        assertThat(get("/api/v1/lab/worklist?stage=verify", nurse).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        JsonNode collected = data(post("/api/v1/lab/orders/" + id + "/collect", nurse, null));
        String barcode = collected.at("/samples/0/barcode").asText();
        assertThat(barcode).startsWith("BOLE2701040001").hasSize(15);
        assertThat(LabRules.barcodeValid(barcode)).isTrue();
        assertThat(collected.at("/samples/0/collectedByName").asText()).isEqualTo("Tigist Alemu");
        assertThat(code(post("/api/v1/lab/orders/" + id + "/collect", nurse, null))).isEqualTo("NOT_AWAITING_COLLECTION");

        // A mistyped number is caught by the check digit, not taken for another specimen.
        String mistyped = barcode.substring(0, 13) + (char) ('0' + (barcode.charAt(13) - '0' + 1) % 10) + barcode.charAt(14);
        assertThat(code(post("/api/v1/lab/specimens/receive", tech, Map.of("barcode", mistyped))))
                .isEqualTo("BARCODE_MISTYPED");
        assertThat(code(post("/api/v1/lab/orders/" + id + "/results", tech, results("10.2", "Hypochromic", null, null))))
                .isEqualTo("SPECIMEN_NOT_RECEIVED");
        assertThat(data(post("/api/v1/lab/specimens/receive", tech, Map.of("barcode", barcode.toLowerCase())))
                .get("status").asText()).isEqualTo("RECEIVED");
        assertThat(code(post("/api/v1/lab/specimens/receive", tech, Map.of("barcode", barcode))))
                .isEqualTo("SPECIMEN_ALREADY_RECEIVED");

        // Every analyte, to its precision.
        Map<String, Object> onlyHgb = Map.of("results", List.of(Map.of("analyteCode", "HGB", "numericValue", "10.2")));
        assertThat(code(post("/api/v1/lab/orders/" + id + "/results", tech, onlyHgb))).isEqualTo("RESULT_MISSING");
        assertThat(code(post("/api/v1/lab/orders/" + id + "/results", tech, results("10.25", "x", null, null))))
                .isEqualTo("RESULT_PRECISION");
        JsonNode entered = data(post("/api/v1/lab/orders/" + id + "/results", tech, results("10.20", "Hypochromic", null,
                null)));
        assertThat(entered.get("status").asText()).isEqualTo("RESULTED");
        JsonNode hgb = entered.at("/results/0");
        assertThat(hgb.get("flag").asText()).isEqualTo("LOW");
        assertThat(hgb.get("numericValue").asText()).isEqualTo("10.2");
        assertThat(hgb.get("rangeLabel").asText()).isEqualTo("Female, 18 years and over");
        assertThat(hgb.get("referenceLow").asText()).isEqualTo("12");
        assertThat(entered.at("/results/1/flag").isNull()).isTrue();

        // The doctor does not see results before they are verified.
        JsonNode early = data(get("/api/v1/lab/orders/" + id, doctor));
        assertThat(early.get("results")).isEmpty();
        assertThat(early.get("pendingEntry").asBoolean()).isTrue();

        // A correction names the entry it replaces.
        assertThat(code(post("/api/v1/lab/orders/" + id + "/results", path, results("10.4", "Hypochromic", null, null))))
                .isEqualTo("RESULTS_CHANGED");
        JsonNode corrected = data(post("/api/v1/lab/orders/" + id + "/results", tech,
                results("10.4", "Hypochromic, microcytic", UUID.fromString(hgb.get("entryId").asText()), null)));
        assertThat(corrected.get("results")).hasSize(2);
        assertThat(corrected.at("/results/0/numericValue").asText()).isEqualTo("10.4");
        assertThat(data(get("/api/v1/lab/worklist?stage=verify", path))).extracting(r -> r.get("id").asText())
                .containsExactly(id.toString());

        // A non-critical result may be verified by whoever entered it; here the pathologist does.
        CLOCK.advance(Duration.ofMinutes(20));
        JsonNode released = data(post("/api/v1/lab/orders/" + id + "/verify", path, null));
        assertThat(released.get("status").asText()).isEqualTo("RELEASED");
        assertThat(released.at("/results/0/verifiedByName").asText()).isEqualTo("Lemlem Haile");
        assertThat(code(post("/api/v1/lab/orders/" + id + "/verify", path, null))).isEqualTo("NOTHING_TO_VERIFY");
        assertThat(jdbc.queryForObject("""
                SELECT (payload->>'hasCritical') || (payload->>'amended') FROM outbox_event
                WHERE aggregate_type = 'laboratory' AND event_type = 'LabResultReleased' AND aggregate_id = ?""",
                String.class, id)).isEqualTo("falsefalse");

        JsonNode seen = data(get("/api/v1/lab/orders?encounterId=" + released.get("encounterId").asText(), doctor)).get(0);
        assertThat(seen.get("results")).hasSize(2);
        assertThat(seen.get("awaitingReview").asBoolean()).isTrue();
        assertThat(code(post("/api/v1/lab/orders/" + id + "/review", tech, null))).isEqualTo("ACCESS_DENIED");

        // It waits on the ordering doctor's own list, and no one else's, until it is reviewed.
        JsonNode waiting = data(get("/api/v1/lab/orders/to-review", doctor));
        assertThat(waiting).extracting(r -> r.get("id").asText()).containsExactly(id.toString());
        assertThat(waiting.at("/0/abnormal").asBoolean()).isTrue();
        assertThat(waiting.at("/0/critical").asBoolean()).isFalse();
        assertThat(waiting.at("/0/results").isMissingNode()).as("no values on the list").isTrue();
        String colleague = token(UUID.randomUUID(), "Hanna Girma", bole, "DOCTOR", "order.place");
        assertThat(data(get("/api/v1/lab/orders/to-review", colleague))).isEmpty();
        assertThat(get("/api/v1/lab/orders/to-review", tech).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        JsonNode reviewed = data(post("/api/v1/lab/orders/" + id + "/review", doctor, null));
        assertThat(reviewed.get("awaitingReview").asBoolean()).isFalse();
        assertThat(data(get("/api/v1/lab/orders/to-review", doctor))).isEmpty();
        assertThat(reviewed.get("reviewedByName").asText()).isEqualTo("Abebe Kebede");
        assertThat(data(get("/api/v1/lab/worklist?stage=released", tech))).hasSize(1);
        assertThat(code(post("/api/v1/lab/orders/" + stat + "/review", doctor, null))).isEqualTo("NOT_RELEASED");
    }

    @Test
    @DisplayName("A critical value: the call and read-back are recorded, and a second person releases it")
    void critical() {
        defineTest("HB");
        UUID id = received(PATIENTS.patient("ACTIVE", "MALE", 60), "HB");
        JsonNode entered = data(post("/api/v1/lab/orders/" + id + "/results", path, results("6.5", "Normocytic", null,
                null)));
        assertThat(entered.at("/results/0/flag").asText()).isEqualTo("PANIC_LOW");
        assertThat(entered.at("/results/0/rangeLabel").asText()).isEqualTo("Male, 18 years and over");
        assertThat(entered.get("criticalPending").asBoolean()).isTrue();
        assertThat(code(post("/api/v1/lab/orders/" + id + "/verify", path2, null))).isEqualTo("CRITICAL_CALL_REQUIRED");

        assertThat(code(post("/api/v1/lab/orders/" + id + "/critical-call", path,
                Map.of("calledTo", "Dr Abebe, ward 3", "readBack", false)))).isEqualTo("VALIDATION_FAILED");
        JsonNode called = data(post("/api/v1/lab/orders/" + id + "/critical-call", path,
                Map.of("calledTo", "Dr Abebe, ward 3", "readBack", true)));
        assertThat(called.at("/results/0/criticalCalledTo").asText()).isEqualTo("Dr Abebe, ward 3");
        assertThat(called.get("criticalPending").asBoolean()).isFalse();

        assertThat(code(post("/api/v1/lab/orders/" + id + "/verify", path, null))).isEqualTo("SECOND_PERSON_REQUIRED");
        assertThat(data(post("/api/v1/lab/orders/" + id + "/verify", path2, null)).get("status").asText())
                .isEqualTo("RELEASED");
        assertThat(jdbc.queryForObject("SELECT payload->>'hasCritical' FROM outbox_event WHERE aggregate_id = ? "
                + "AND event_type = 'LabResultReleased'", String.class, id)).isEqualTo("true");
        assertThat(code(post("/api/v1/lab/orders/" + id + "/critical-call", path,
                Map.of("calledTo", "Dr Abebe", "readBack", true)))).isEqualTo("NO_CRITICAL_VALUES");
    }

    @Test
    @DisplayName("Amending a released result: a reason, verification again, and the doctor reviews afresh")
    void amendment() {
        defineTest("HB");
        UUID id = received(PATIENTS.patient("ACTIVE", "FEMALE", 30), "HB");
        UUID first = UUID.fromString(data(post("/api/v1/lab/orders/" + id + "/results", tech,
                results("13", "Normal", null, null))).at("/results/0/entryId").asText());
        data(post("/api/v1/lab/orders/" + id + "/verify", path, null));
        data(post("/api/v1/lab/orders/" + id + "/review", doctor, null));
        CLOCK.advance(Duration.ofHours(1));

        assertThat(code(post("/api/v1/lab/orders/" + id + "/results", tech, results("11", "Normal", first, null))))
                .isEqualTo("RESULTS_CHANGED");
        assertThat(code(post("/api/v1/lab/orders/" + id + "/results", tech, results("11", "Normal", null, " "))))
                .isEqualTo("AMENDMENT_REASON_REQUIRED");
        JsonNode amending = data(post("/api/v1/lab/orders/" + id + "/results", tech,
                results("11", "Normal", null, "Sample mislabelled on the analyser run")));
        assertThat(amending.get("status").asText()).isEqualTo("RELEASED");
        // Until the amendment is verified the doctor still sees the released value.
        JsonNode meanwhile = data(get("/api/v1/lab/orders/" + id, doctor));
        assertThat(meanwhile.at("/results/0/numericValue").asText()).isEqualTo("13");
        assertThat(meanwhile.get("results")).hasSize(2);
        assertThat(data(get("/api/v1/lab/worklist?stage=verify", path)).get(0).get("amendment").asBoolean()).isTrue();

        CLOCK.advance(Duration.ofMinutes(5));
        JsonNode amended = data(post("/api/v1/lab/orders/" + id + "/verify", path, null));
        assertThat(amended.get("amended").asBoolean()).isTrue();
        assertThat(amended.get("awaitingReview").asBoolean()).isTrue();
        assertThat(amended.at("/results/0/numericValue").asText()).isEqualTo("11");
        assertThat(amended.at("/results/0/flag").asText()).isEqualTo("LOW");
        assertThat(amended.at("/results/0/amendmentReason").asText()).isEqualTo("Sample mislabelled on the analyser run");
        assertThat(jdbc.queryForList("SELECT status FROM lab_results WHERE lab_order_id = ? ORDER BY entered_at, position",
                String.class, id)).containsExactly("SUPERSEDED", "SUPERSEDED", "VERIFIED", "VERIFIED");
        assertThat(jdbc.queryForObject("SELECT payload->>'amended' FROM outbox_event WHERE aggregate_id = ? "
                + "ORDER BY occurred_at DESC LIMIT 1", String.class, id)).isEqualTo("true");
    }

    @Test
    @DisplayName("Orders the laboratory cannot do are refused with the reason; repeats are ignored; rejected specimens go back")
    void refusalsAndRejections() {
        defineTest("HB");
        Map<String, Object> old = test("ESR", "ESR", List.of(analyte("ESR", "ESR", "NUMERIC", "mm/h", 0, List.of())));
        old.put("active", false);
        data(post("/api/v1/lab/tests", path, old));
        UUID patient = PATIENTS.patient("ACTIVE", null, null);

        UUID unknown = order(patient, "NOPE", "ROUTINE");
        UUID inactive = order(patient, "ESR", "ROUTINE");
        JsonNode refused = data(get("/api/v1/lab/orders/" + unknown, doctor));
        assertThat(refused.get("status").asText()).isEqualTo("REFUSED");
        assertThat(refused.get("refusedReason").asText()).contains("no test with the code NOPE");
        assertThat(data(get("/api/v1/lab/orders/" + inactive, doctor)).get("refusedReason").asText())
                .isEqualTo("ESR is not offered at present.");
        assertThat(code(post("/api/v1/lab/orders/" + unknown + "/collect", nurse, null))).isEqualTo("NOT_AWAITING_COLLECTION");

        // The same clinical order delivered twice makes one laboratory order.
        UUID clinical = UUID.randomUUID();
        var in = new health.selam.hms.laboratory.orders.LabDtos.IncomingOrder(clinical, UUID.randomUUID(), org, bole,
                patient, "HB", "URGENT", doctorId, "Abebe Kebede", CLOCK.instant());
        lab.receive(in);
        lab.receive(in);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM lab_orders WHERE clinical_order_id = ?", Integer.class,
                clinical)).isEqualTo(1);

        // A haemolysed specimen is rejected; the order is collected again with a new barcode.
        UUID id = received(patient, "HB");
        JsonNode rejected = data(post("/api/v1/lab/orders/" + id + "/reject-specimen", tech,
                Map.of("reason", "Haemolysed")));
        assertThat(rejected.get("status").asText()).isEqualTo("AWAITING_COLLECTION");
        String old1 = rejected.at("/samples/0/barcode").asText();
        assertThat(rejected.at("/samples/0/status").asText()).isEqualTo("REJECTED");
        assertThat(code(post("/api/v1/lab/specimens/receive", tech, Map.of("barcode", old1)))).isEqualTo("SPECIMEN_REJECTED");
        JsonNode again = data(post("/api/v1/lab/orders/" + id + "/collect", nurse, null));
        assertThat(again.at("/samples/1/barcode").asText()).startsWith("BOLE2701040002");

        // A patient of unknown sex and age gets no range: the value is stored without a flag.
        data(post("/api/v1/lab/specimens/receive", tech, Map.of("barcode", again.at("/samples/1/barcode").asText())));
        JsonNode unflagged = data(post("/api/v1/lab/orders/" + id + "/results", tech, results("5", "x", null, null)));
        assertThat(unflagged.at("/results/0/flag").isNull()).isTrue();
        assertThat(unflagged.at("/results/0/rangeLabel").isNull()).isTrue();
    }

    @Test
    @DisplayName("Branches are separate, patients are checked, and results cannot be deleted or rewritten in the database")
    void isolationAndGuards() {
        defineTest("HB");
        UUID id = received(PATIENTS.patient("ACTIVE", "FEMALE", 40), "HB");
        assertThat(get("/api/v1/lab/orders/" + id, piassaTech).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(data(get("/api/v1/lab/worklist?stage=enter", piassaTech))).isEmpty();
        assertThat(code(post("/api/v1/lab/orders/" + id + "/collect", piassaTech, null))).isEqualTo("LAB_ORDER_NOT_FOUND");
        assertThat(get("/api/v1/lab/worklist?stage=enter", doctor).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(code(get("/api/v1/lab/worklist?stage=everything", tech))).isEqualTo("UNKNOWN_STAGE");

        UUID elsewhere = order(PATIENTS.atAnotherBranch(), "HB", "ROUTINE");
        assertThat(get("/api/v1/lab/orders/" + elsewhere, doctor).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        data(post("/api/v1/lab/orders/" + id + "/results", tech, results("13", "Normal", null, null)));
        data(post("/api/v1/lab/orders/" + id + "/verify", path, null));
        UUID row = jdbc.queryForObject("SELECT id FROM lab_results WHERE lab_order_id = ? AND analyte_code = 'HGB'",
                UUID.class, id);
        List<Runnable> tampering = new ArrayList<>(List.of(
                () -> jdbc.update("DELETE FROM lab_results WHERE id = ?", row),
                () -> jdbc.update("UPDATE lab_results SET numeric_value = 9 WHERE id = ?", row),
                () -> jdbc.update("UPDATE lab_results SET status = 'ENTERED' WHERE id = ?", row),
                () -> jdbc.update("DELETE FROM lab_samples WHERE lab_order_id = ?", id),
                () -> jdbc.update("DELETE FROM lab_orders WHERE id = ?", id)));
        for (Runnable r : tampering) {
            assertThatThrownBy(r::run).hasMessageContaining("ERROR");
        }
    }
}
