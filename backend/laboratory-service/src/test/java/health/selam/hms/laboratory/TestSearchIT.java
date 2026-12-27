package health.selam.hms.laboratory;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import health.selam.hms.laboratory.orders.LabDtos.IncomingOrder;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;

class TestSearchIT extends LabIT {

    @Test
    @DisplayName("Starter tests are copied unoffered, without ranges, and found only once the laboratory offers them")
    void starter() {
        assertThat(get("/api/v1/lab/tests/starter", doctor).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        JsonNode list = data(get("/api/v1/lab/tests/starter", path));
        assertThat(list.size()).isGreaterThan(100);
        JsonNode added = data(post("/api/v1/lab/tests/starter", path, Map.of("codes", List.of("CBC", "HGB"))));
        assertThat(added).hasSize(2).allSatisfy(t -> {
            assertThat(t.get("active").asBoolean()).isFalse();
            assertThat(t.get("loincCode").isNull()).isTrue();
            assertThat(t.at("/analytes/0/ranges")).isEmpty();
        });
        assertThat(found("cbc")).isEmpty();
        // Asked again, a test the laboratory has since changed is left alone.
        offer(added.get(0));
        assertThat(data(post("/api/v1/lab/tests/starter", path, Map.of("codes", List.of("CBC"))))).isEmpty();
        assertThat(found("cbc")).containsExactly("CBC");
        assertThat(code(post("/api/v1/lab/tests/starter", path, Map.of("codes", List.of("NOPE")))))
                .isEqualTo("STARTER_TEST_NOT_FOUND");
    }

    @Test
    @DisplayName("A test is found by name, abbreviation, other name, measure, specimen and spelling, and a typo is said to be one")
    void search() {
        offerStarter();
        assertThat(found("blood count")).startsWith("CBC").contains("RBC", "WBC", "HGB", "HCT", "PLT", "DIFF");
        assertThat(hit("blood count", "HGB").get("partOf").asText()).isEqualTo("Complete blood count (CBC)");
        assertThat(found("full blood count")).startsWith("CBC");
        assertThat(found("haemoglobin")).startsWith("HGB").contains("CBC", "HBA1C");
        assertThat(found("SGPT")).containsExactly("ALT");
        assertThat(found("urinalysis")).startsWith("UA");
        assertThat(found("urine culture")).startsWith("UCULT");
        assertThat(found("sputum")).contains("SPCULT", "AFB");
        assertThat(found("C-reactive")).containsExactly("CRP");
        assertThat(found("creatinine")).startsWith("CREA").contains("RFT").doesNotContain("CK");
        assertThat(found("%")).isEmpty();
        assertThat(search("creatinine").get("approximate").asBoolean()).isFalse();

        JsonNode typo = search("hemoglobn");
        assertThat(typo.get("approximate").asBoolean()).isTrue();
        assertThat(typo.at("/tests/0/code").asText()).isEqualTo("HGB");
        assertThat(found("zzzzqq")).isEmpty();

        assertThat(codes(data(get("/api/v1/lab/tests/search?department=Hormones", doctor))))
                .contains("TSH", "TFT").doesNotContain("CBC");
        assertThat(search("").get("departments").toString()).contains("Hematology", "Microbiology");
    }

    @Test
    @DisplayName("Favourites and the tests a doctor orders come first, and are that person's own")
    void favourites() {
        offerStarter();
        assertThat(found("")).isEmpty();
        String crp = hit("crp", "CRP").get("id").asText();
        assertThat(put("/api/v1/lab/tests/" + crp + "/favourite", doctor, null).getStatusCode())
                .isEqualTo(HttpStatus.NO_CONTENT);
        put("/api/v1/lab/tests/" + crp + "/favourite", doctor, null);
        order(UUID.randomUUID(), "TSH", "ROUTINE");
        assertThat(found("")).containsExactly("CRP", "TSH");
        assertThat(hit("", "CRP").get("favourite").asBoolean()).isTrue();
        assertThat(hit("", "TSH").get("orderedByYou").asInt()).isEqualTo(1);
        assertThat(codes(data(get("/api/v1/lab/tests/search", nurse)))).isEmpty();
        exchange(HttpMethod.DELETE, "/api/v1/lab/tests/" + crp + "/favourite", doctor, null);
        assertThat(found("")).containsExactly("TSH");
        assertThat(put("/api/v1/lab/tests/" + UUID.randomUUID() + "/favourite", doctor, null).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    @DisplayName("A LOINC code is kept and searched, and refused when its check digit is wrong")
    void loinc() {
        Map<String, Object> t = haemoglobinTest("HB");
        t.put("loincCode", "718-8");
        assertThat(code(post("/api/v1/lab/tests", path, t))).isEqualTo("LOINC_MISTYPED");
        t.put("loincCode", "718-7");
        t.put("synonyms", List.of("Hb level"));
        JsonNode saved = data(post("/api/v1/lab/tests", path, t));
        assertThat(saved.get("loincCode").asText()).isEqualTo("718-7");
        assertThat(saved.at("/synonyms/0").asText()).isEqualTo("Hb level");
        assertThat(found("718-7")).containsExactly("HB");
    }

    @Test
    @DisplayName("The doctor's indication and note reach the laboratory, with the container and how to collect")
    void indication() {
        offerStarter();
        UUID clinical = UUID.randomUUID();
        lab.receive(new IncomingOrder(clinical, UUID.randomUUID(), org, bole, PATIENTS.patient("ACTIVE", "FEMALE", 36),
                "UCULT", "URGENT", doctorId, "Abebe Kebede", CLOCK.instant(), "Dysuria for three days", "On no antibiotics"));
        UUID id = jdbc.queryForObject("SELECT id FROM lab_orders WHERE clinical_order_id = ?", UUID.class, clinical);
        JsonNode order = data(get("/api/v1/lab/orders/" + id, nurse));
        assertThat(order.get("clinicalIndication").asText()).isEqualTo("Dysuria for three days");
        assertThat(order.get("instructions").asText()).isEqualTo("On no antibiotics");
        assertThat(order.get("container").asText()).isEqualTo("Sterile urine container");
        assertThat(order.get("collectionInstructions").asText()).contains("midstream");
    }

    private void offerStarter() {
        List<String> codes = new ArrayList<>();
        data(get("/api/v1/lab/tests/starter", path)).forEach(t -> codes.add(t.get("code").asText()));
        data(post("/api/v1/lab/tests/starter", path, Map.of("codes", codes)));
        jdbc.update("UPDATE lab_test_catalog SET active = TRUE WHERE organization_id = ?", org);
    }

    private void offer(JsonNode test) {
        @SuppressWarnings("unchecked")
        Map<String, Object> change = json.convertValue(test, Map.class);
        change.put("active", true);
        data(put("/api/v1/lab/tests/" + test.get("id").asText(), path, change));
    }

    private JsonNode search(String q) {
        return data(get("/api/v1/lab/tests/search?q=" + q, doctor)); // the client encodes it
    }

    private JsonNode hit(String q, String code) {
        for (JsonNode t : search(q).get("tests")) {
            if (t.get("code").asText().equals(code)) {
                return t;
            }
        }
        throw new AssertionError(code + " was not found by " + q);
    }

    private List<String> found(String q) {
        return codes(search(q));
    }

    private static List<String> codes(JsonNode view) {
        List<String> codes = new ArrayList<>();
        view.get("tests").forEach(t -> codes.add(t.get("code").asText()));
        return codes;
    }
}
