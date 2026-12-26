package health.selam.hms.laboratory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import health.selam.hms.laboratory.analysers.AnalyserListener;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.TestPropertySource;

/** Analysers over real sockets: what they send, what they are answered, and how it becomes a result. */
@TestPropertySource(properties = {"selam.analysers.bind-address=127.0.0.1", "selam.analysers.hl7-port=0",
        "selam.analysers.astm-port=0"})
class AnalyserIT extends LabIT {

    @Autowired AnalyserListener listener;

    @Test
    @DisplayName("HL7: readings wait for the technician, then are flagged, verified and released as the analyser's")
    void hl7ToRelease() throws Exception {
        defineTest("HB");
        String sender = register("HL7_V2", null, "HB");
        UUID patient = PATIENTS.patientWithMrn("FEMALE", 34, bole, "BOLE-000001");
        UUID id = received(patient, "HB");
        String barcode = barcode(id);
        assertThat(row("enter", id).get("analyserSent").asBoolean()).isFalse();

        String message = oru(sender, "1", barcode, "BOLE-000001", "10.24", "g/dL");
        assertThat(hl7(message)).contains("MSA|AA|1|");
        // The acknowledgement was lost, so the analyser sends the same message again: kept once.
        assertThat(hl7(message)).contains("MSA|AA|1|");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM lab_analyser_runs WHERE organization_id = ?",
                Integer.class, org)).isEqualTo(1);

        // Nothing was entered on anyone's behalf.
        assertThat(row("enter", id).get("analyserSent").asBoolean()).isTrue();
        assertThat(data(get("/api/v1/lab/orders/" + id, tech)).get("results")).isEmpty();
        assertThat(get("/api/v1/lab/orders/" + id + "/analyser-readings", doctor).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        JsonNode readings = readings(id);
        assertThat(readings.at("/readings/0/numericValue").asText()).isEqualTo("10.2");
        assertThat(readings.at("/readings/0/sentValue").asText()).isEqualTo("10.24");
        assertThat(readings.at("/readings/0/problem").isNull()).isTrue();
        assertThat(readings.at("/unmappedCodes/0").asText()).isEqualTo("MCV");
        String reading = readings.at("/readings/0/id").asText();

        // A value cannot be passed off as the analyser's.
        assertThat(code(post(results(id), tech, accept(reading, "14", "Hypochromic")))).isEqualTo("RESULT_TWO_SOURCES");
        assertThat(code(post(results(id), tech, accept(UUID.randomUUID().toString(), null, "Hypochromic"))))
                .isEqualTo("ANALYSER_READING_CHANGED");

        JsonNode entered = data(post(results(id), tech, accept(reading, null, "Hypochromic")));
        assertThat(entered.at("/results/0/numericValue").asText()).isEqualTo("10.2");
        assertThat(entered.at("/results/0/flag").asText()).isEqualTo("LOW");
        assertThat(entered.at("/results/0/source").asText()).isEqualTo("ANALYSER");
        assertThat(entered.at("/results/0/analyserName").asText()).isEqualTo("Haematology 1");
        assertThat(entered.at("/results/0/enteredByName").asText()).isEqualTo("Dawit Girma");
        assertThat(entered.at("/results/1/source").asText()).isEqualTo("MANUAL");
        assertThat(data(get("/api/v1/lab/orders/" + id, doctor)).get("results")).isEmpty();
        assertThatThrownBy(() -> jdbc.update("UPDATE lab_results SET analyser_name = 'x' WHERE lab_order_id = ?", id))
                .hasMessageContaining("keeps its source");
        assertThat(data(post("/api/v1/lab/orders/" + id + "/verify", path, null)).get("status").asText())
                .isEqualTo("RELEASED");
        assertThatThrownBy(() -> jdbc.update("UPDATE lab_analyser_readings SET value = '14' WHERE id = ?",
                UUID.fromString(reading))).hasMessageContaining("never changed");
    }

    @Test
    @DisplayName("A critical value from an analyser still needs the call and a second person")
    void critical() throws Exception {
        defineTest("HB");
        String sender = register("HL7_V2", null, "HB");
        UUID id = received(PATIENTS.patient("ACTIVE", "FEMALE", 34), "HB");
        hl7(oru(sender, "1", barcode(id), "", "6.1", "g/dL"));
        String reading = readings(id).at("/readings/0/id").asText();
        JsonNode entered = data(post(results(id), path, accept(reading, null, "Film")));
        assertThat(entered.at("/results/0/flag").asText()).isEqualTo("PANIC_LOW");
        assertThat(code(post("/api/v1/lab/orders/" + id + "/verify", path, null))).isEqualTo("CRITICAL_CALL_REQUIRED");
        data(post("/api/v1/lab/orders/" + id + "/critical-call", path, Map.of("calledTo", "Ward 3", "readBack", true)));
        assertThat(code(post("/api/v1/lab/orders/" + id + "/verify", path, null))).isEqualTo("SECOND_PERSON_REQUIRED");
        data(post("/api/v1/lab/orders/" + id + "/verify", path2, null));
    }

    @Test
    @DisplayName("A newer reading replaces an older one, even when the newer cannot be used")
    void newest() throws Exception {
        defineTest("HB");
        String sender = register("HL7_V2", null, "HB");
        UUID id = received(PATIENTS.patientWithMrn("FEMALE", 34, bole, "BOLE-000002"), "HB");
        String barcode = barcode(id);
        hl7(oru(sender, "1", barcode, "", "10.2", "g/dL"));
        String first = readings(id).at("/readings/0/id").asText();
        hl7(oru(sender, "2", barcode, "", ">25", "g/dL"));
        assertThat(code(post(results(id), tech, accept(first, null, "Film")))).isEqualTo("ANALYSER_READING_CHANGED");
        JsonNode latest = readings(id).at("/readings/0");
        assertThat(latest.get("problem").asText()).contains(">25");
        assertThat(code(post(results(id), tech, accept(latest.get("id").asText(), null, "Film"))))
                .isEqualTo("ANALYSER_READING_UNUSABLE");
        hl7(oru(sender, "3", barcode, "", "102", "g/L"));
        assertThat(readings(id).at("/readings/0/problem").asText()).contains("g/L");
        hl7(oru(sender, "4", barcode, "BOLE-000099", "10.2", "g/dL"));
        assertThat(readings(id).at("/readings/0/problem").asText()).contains("another patient");
        // The technician can still type what they read off the instrument.
        JsonNode typed = data(post(results(id), tech, results("10.2", "Film", null, null)));
        assertThat(typed.at("/results/0/source").asText()).isEqualTo("MANUAL");
    }

    @Test
    @DisplayName("Unknown, rejected and control specimens never reach an order, but the laboratory sees them")
    void unmatched() throws Exception {
        defineTest("HB");
        String sender = register("HL7_V2", null, "HB");
        UUID id = received(PATIENTS.patient("ACTIVE", "MALE", 40), "HB");
        String barcode = barcode(id);
        assertThat(hl7(oru(sender, "1", "NOT-OURS", "", "10.2", "g/dL"))).contains("MSA|AA|1|");
        hl7(oru(sender, "2", barcode, "", "10.2", "g/dL").replace("|P|2.5.1", "|Q|2.5.1"));
        assertThat(readings(id).get("readings")).isEmpty();
        hl7(oru(sender, "3", barcode, "", "10.2", "g/dL"));
        assertThat(readings(id).get("readings")).hasSize(1);
        data(post("/api/v1/lab/orders/" + id + "/reject-specimen", tech, Map.of("reason", "Clotted")));
        assertThat(readings(id).get("readings")).isEmpty();

        assertThat(data(get("/api/v1/lab/analysers/runs", tech))).extracting(r -> r.get("state").asText())
                .containsExactly("SPECIMEN_REJECTED", "QC", "SPECIMEN_UNKNOWN");
        assertThat(data(get("/api/v1/lab/analysers/runs?unmatchedOnly=true", tech)))
                .extracting(r -> r.get("specimenIds").asText()).containsExactly(barcode, "NOT-OURS");
        assertThat(data(get("/api/v1/lab/analysers/runs", piassaTech))).isEmpty();
        assertThat(get("/api/v1/lab/analysers/runs", nurse).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    @DisplayName("ASTM: frames are checked and acknowledged, a repeated frame is not read twice, and the message lands")
    void astm() throws Exception {
        defineTest("HB");
        String sender = register("ASTM", "127.0.0.1", "HB");
        UUID id = received(PATIENTS.patient("ACTIVE", "MALE", 40), "HB");
        try (Socket s = new Socket("127.0.0.1", listener.astmPort())) {
            s.setSoTimeout(10_000);
            assertThat(say(s, new byte[] {5})).isEqualTo(6);
            byte[] header = frame(1, "H|\\^&|||" + sender + "\r", 3);
            byte[] damaged = header.clone();
            damaged[4] = 'x';
            assertThat(say(s, damaged)).isEqualTo(0x15);
            assertThat(say(s, header)).isEqualTo(6);
            assertThat(say(s, header)).isEqualTo(6);
            assertThat(say(s, frame(3, "P|1\r", 3))).isEqualTo(0x15);
            assertThat(say(s, frame(2, "P|1\rO|1|" + barcode(id) + "||^^^H", 0x17))).isEqualTo(6);
            assertThat(say(s, frame(3, "GB|R\rR|1|^^^HGB|14.9|g/dL||N||F\r", 3))).isEqualTo(6);
            assertThat(readings(id).get("readings")).isEmpty();
            assertThat(say(s, frame(4, "L|1|N\r", 3))).isEqualTo(6);
            // Acknowledged means kept: no waiting for the end of the transmission.
            assertThat(readings(id).at("/readings/0/numericValue").asText()).isEqualTo("14.9");
            s.getOutputStream().write(4);

            // A sender nobody registered is never acknowledged.
            assertThat(say(s, new byte[] {5})).isEqualTo(6);
            assertThat(say(s, frame(1, "H|\\^&|||STRANGER\rO|1|1\rR|1|^^^A|1\rL|1\r", 3))).isEqualTo(0x15);
        }
    }

    @Test
    @DisplayName("Only a registered sender, in use, from its own address, is accepted")
    void senders() throws Exception {
        defineTest("HB");
        assertThat(hl7(oru("STRANGER", "9", "X", "", "1", "g/dL"))).contains("MSA|AR|9|");
        String elsewhere = register("HL7_V2", "10.1.2.3", "HB");
        assertThat(hl7(oru(elsewhere, "1", "X", "", "1", "g/dL"))).contains("MSA|AR|1|");

        Map<String, Object> body = analyser("HL7_V2", elsewhere, "10.1.2.3", "HB");
        assertThat(code(post("/api/v1/lab/analysers", path, body))).isEqualTo("ANALYSER_SENDER_TAKEN");
        assertThat(post("/api/v1/lab/analysers", tech, body).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        JsonNode a = data(get("/api/v1/lab/analysers", tech)).get(0);
        body.put("address", null);
        body.put("version", a.get("version").asLong());
        String at = "/api/v1/lab/analysers/" + a.get("id").asText();
        assertThat(data(put(at, path, body)).at("/codes/0/analyteName").asText()).isEqualTo("Haemoglobin");
        assertThat(code(put(at, path, body))).isEqualTo("LAB_ANALYSER_CHANGED");
        assertThat(hl7(oru(elsewhere, "2", "X", "", "1", "g/dL"))).contains("MSA|AA|2|");
        assertThat(data(get("/api/v1/lab/analysers", tech)).at("/0/lastMessageAt").isNull()).isFalse();

        body.put("version", 1);
        body.put("active", false);
        data(put(at, path, body));
        assertThat(hl7(oru(elsewhere, "3", "X", "", "1", "g/dL"))).contains("MSA|AR|3|");

        body.put("version", 2);
        body.put("codes", List.of(Map.of("code", "HGB", "testCode", "HB", "analyteCode", "NOPE")));
        assertThat(code(put(at, path, body))).isEqualTo("ANALYTE_UNKNOWN");
        body.put("codes", List.of(Map.of("code", "HGB", "testCode", "HB", "analyteCode", "HGB"),
                Map.of("code", "HB2", "testCode", "HB", "analyteCode", "HGB")));
        assertThat(code(put(at, path, body))).isEqualTo("ANALYSER_CODE_DUPLICATE");
    }

    // ---------------------------------------------------------------------------------------------

    private Map<String, Object> analyser(String protocol, String sender, String address, String testCode) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "Haematology 1");
        body.put("protocol", protocol);
        body.put("sender", sender);
        body.put("address", address);
        body.put("active", true);
        body.put("codes", List.of(Map.of("code", "HGB", "testCode", testCode, "analyteCode", "HGB")));
        return body;
    }

    /** Registers an analyser at Bole under a name of its own, since senders are shared by every test's hospital. */
    private String register(String protocol, String address, String testCode) {
        String sender = "SIM-" + UUID.randomUUID().toString().substring(0, 8);
        data(post("/api/v1/lab/analysers", path, analyser(protocol, sender, address, testCode)));
        return sender;
    }

    private String barcode(UUID order) {
        return jdbc.queryForObject("SELECT barcode FROM lab_samples WHERE lab_order_id = ? AND status <> 'REJECTED'",
                String.class, order);
    }

    private JsonNode row(String stage, UUID id) {
        for (JsonNode r : data(get("/api/v1/lab/worklist?stage=" + stage, tech))) {
            if (r.get("id").asText().equals(id.toString())) {
                return r;
            }
        }
        throw new AssertionError("not on the list");
    }

    private JsonNode readings(UUID id) {
        CLOCK.advance(Duration.ofSeconds(1));
        return data(get("/api/v1/lab/orders/" + id + "/analyser-readings", tech));
    }

    private static String results(UUID id) {
        return "/api/v1/lab/orders/" + id + "/results";
    }

    private static Map<String, Object> accept(String reading, String typed, String film) {
        Map<String, Object> hgb = new LinkedHashMap<>();
        hgb.put("analyteCode", "HGB");
        hgb.put("analyserReadingId", reading);
        hgb.put("numericValue", typed);
        return Map.of("results", List.of(hgb, Map.of("analyteCode", "FILM", "textValue", film)));
    }

    private static String oru(String sender, String control, String barcode, String mrn, String value, String unit) {
        return String.join("\r", "MSH|^~\\&|" + sender + "|LAB|||20270104081500||ORU^R01|" + control + "|P|2.5.1",
                "PID|1||" + mrn, "OBR|1|" + barcode + "||CBC", "OBX|1|NM|HGB||" + value + "|" + unit + "|||||F",
                "OBX|2|NM|MCV||88|fL|||||F", "");
    }

    private String hl7(String message) throws IOException {
        try (Socket s = new Socket("127.0.0.1", listener.hl7Port())) {
            s.setSoTimeout(10_000);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            out.write(0x0B);
            out.writeBytes(message.getBytes(StandardCharsets.UTF_8));
            out.write(0x1C);
            out.write(0x0D);
            s.getOutputStream().write(out.toByteArray());
            ByteArrayOutputStream in = new ByteArrayOutputStream();
            int b;
            while ((b = s.getInputStream().read()) >= 0 && b != 0x1C) {
                in.write(b);
            }
            return in.toString(StandardCharsets.UTF_8);
        }
    }

    private static int say(Socket s, byte[] bytes) throws IOException {
        s.getOutputStream().write(bytes);
        return s.getInputStream().read();
    }

    private static byte[] frame(int number, String text, int end) {
        byte[] body = (number + text).getBytes(StandardCharsets.UTF_8);
        int sum = end;
        for (byte b : body) {
            sum += b;
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(2);
        out.writeBytes(body);
        out.write(end);
        out.writeBytes("%02X\r\n".formatted(sum & 0xFF).getBytes(StandardCharsets.US_ASCII));
        return out.toByteArray();
    }
}
