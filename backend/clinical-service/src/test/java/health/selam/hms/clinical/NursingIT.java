package health.selam.hms.clinical;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class NursingIT extends ClinicalIT {

    UUID meronId;
    String meron;        // ward nurse: observes and gives medicines
    String tsehay;       // a second ward nurse, the witness
    String abebe;        // doctor: observes, reads, does not give medicines
    String piassaWard;   // a nurse at another branch

    @BeforeEach
    void ward() {
        CLOCK.set(NOW);
        meronId = UUID.randomUUID();
        meron = token(meronId, "Meron Tadesse", bole, List.of(bole), "NURSE", "observation.record",
                "medication.administer", "encounter.document");
        tsehay = token(UUID.randomUUID(), "Tsehay Bekele", bole, List.of(bole), "NURSE", "observation.record",
                "medication.administer");
        abebe = token(UUID.randomUUID(), "Abebe Kebede", bole, List.of(bole), "DOCTOR", "observation.record",
                "encounter.document");
        piassaWard = token(UUID.randomUUID(), "Tsion", piassa, List.of(piassa), "NURSE", "observation.record",
                "medication.administer");
    }

    /** As the admission service's PatientAdmitted would leave it. */
    UUID admitted(UUID patient, Instant since) {
        UUID admission = UUID.randomUUID();
        jdbc.update("INSERT INTO patient_stays (admission_id, organization_id, facility_id, patient_id, status, "
                + "updated_at, started_at) VALUES (?, ?, ?, ?, 'ADMITTED', ?, ?)", admission, org, bole, patient,
                Timestamp.from(since), Timestamp.from(since));
        return admission;
    }

    void medicine(String code, String name, String drugClass, boolean controlled) {
        jdbc.update("""
                INSERT INTO medicine_reference (medicine_id, organization_id, code, name, unit_of_issue, drug_class,
                    controlled, active, version) VALUES (?, ?, ?, ?, 'DOSE', ?, ?, true, 1)""",
                UUID.randomUUID(), org, code, name, drugClass, controlled);
    }

    /** A medication order from a ward round, on a signed inpatient encounter. */
    UUID order(UUID patient, String code, String name, String dose, Instant at, Integer days) {
        UUID encounter = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO encounters (id, organization_id, facility_id, patient_id, clinician_id, encounter_type,
                    status, started_at, clinician_name, signed_by, signed_at)
                VALUES (?, ?, ?, ?, ?, 'INPATIENT', 'SIGNED', ?, 'Abebe Kebede', ?, ?)""",
                encounter, org, bole, patient, UUID.randomUUID(), Timestamp.from(at), UUID.randomUUID(), Timestamp.from(at));
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO clinical_orders (id, encounter_id, patient_id, organization_id, facility_id, order_type,
                    item_code, item_name, priority, status, ordered_by, ordered_at, ordered_by_name, dose, route,
                    frequency, duration_days, quantity)
                VALUES (?, ?, ?, ?, ?, 'MEDICATION', ?, ?, 'ROUTINE', 'PLACED', ?, ?, 'Abebe Kebede', ?, 'IV',
                    'Once a day', ?, 5)""",
                id, encounter, patient, org, bole, code, name, UUID.randomUUID(), Timestamp.from(at), dose, days);
        return id;
    }

    static Map<String, Object> fullSet(Instant at, int rr, int spo2, boolean o2, int sbp, int hr, String avpu, String temp) {
        Map<String, Object> m = new HashMap<>();
        m.put("observedAt", at.toString());
        m.put("respiratoryRate", rr);
        m.put("oxygenSaturation", spo2);
        m.put("onOxygen", o2);
        m.put("systolicBp", sbp);
        m.put("diastolicBp", 70);
        m.put("heartRate", hr);
        m.put("consciousness", avpu);
        m.put("temperature", temp);
        return m;
    }

    static Map<String, Object> dose(UUID order, String outcome, Instant at) {
        Map<String, Object> m = new HashMap<>();
        m.put("orderId", order.toString());
        m.put("idempotencyKey", UUID.randomUUID().toString());
        m.put("outcome", outcome);
        m.put("administeredAt", at.toString());
        return m;
    }

    @Test
    @DisplayName("Observations are scored, the sickest come first, and a wrong entry is marked, never changed")
    void observations() {
        UUID septic = PATIENTS.patient("ACTIVE", 67);
        UUID stable = PATIENTS.patient("ACTIVE", 45);
        UUID septicStay = admitted(septic, NOW.minus(Duration.ofDays(1)));
        admitted(stable, NOW.minus(Duration.ofDays(2)));
        String path = "/api/v1/nursing/patients/";

        JsonNode high = data(post(path + septic + "/observations", meron,
                fullSet(NOW.minusSeconds(600), 26, 91, true, 88, 132, "VOICE", "39.4")));
        assertThat(high.get("score").asInt()).isEqualTo(19);
        assertThat(high.get("risk").asText()).isEqualTo("HIGH");
        assertThat(high.get("recordedByName").asText()).isEqualTo("Meron Tadesse");
        JsonNode low = data(post(path + stable + "/observations", abebe,
                fullSet(NOW.minusSeconds(300), 16, 98, false, 120, 72, "ALERT", "36.8")));
        assertThat(low.get("risk").asText()).isEqualTo("LOW");

        Map<String, Object> partial = new HashMap<>(Map.of("observedAt", NOW.toString(), "heartRate", 88));
        JsonNode incomplete = data(post(path + stable + "/observations", meron, partial));
        assertThat(incomplete.get("risk").asText()).isEqualTo("INCOMPLETE");
        assertThat(incomplete.get("score").isNull()).isTrue();

        JsonNode station = data(get("/api/v1/nursing/inpatients", meron));
        assertThat(station.get(0).get("patientId").asText()).as("sickest first").isEqualTo(septic.toString());
        assertThat(station.get(0).get("latestScore").asInt()).isEqualTo(19);

        assertThat(code(post(path + septic + "/observations", meron,
                fullSet(NOW.plus(Duration.ofHours(1)), 16, 98, false, 120, 72, "ALERT", "36.8"))))
                .isEqualTo("TIME_IN_FUTURE");
        assertThat(post(path + septic + "/observations", meron,
                fullSet(NOW, 16, 101, false, 120, 72, "ALERT", "36.8")).getStatusCode().value())
                .as("a saturation of 101 is a typing error").isEqualTo(400);
        Map<String, Object> noAir = fullSet(NOW, 16, 98, false, 120, 72, "ALERT", "36.8");
        noAir.remove("onOxygen");
        assertThat(code(post(path + septic + "/observations", meron, noAir))).isEqualTo("OXYGEN_REQUIRED");

        UUID outpatient = attending(PATIENTS.patient("ACTIVE", 30), bole);
        assertThat(code(post(path + outpatient + "/observations", meron,
                fullSet(NOW, 16, 98, false, 120, 72, "ALERT", "36.8")))).isEqualTo("NOT_ADMITTED");
        assertThat(code(get(path + septic + "/observations", piassaWard))).as("another branch's ward")
                .isEqualTo("CARE_RELATIONSHIP_REQUIRED");
        assertThat(post(path + septic + "/observations", desk, Map.of("observedAt", NOW.toString(), "heartRate", 80))
                .getStatusCode().value()).isEqualTo(403);

        String id = high.get("id").asText();
        JsonNode marked = data(post("/api/v1/nursing/observations/" + id + "/entered-in-error", meron,
                Map.of("reason", "Recorded on the wrong patient's chart")));
        assertThat(marked.get("errorMarkedByName").asText()).isEqualTo("Meron Tadesse");
        assertThat(code(post("/api/v1/nursing/observations/" + id + "/entered-in-error", meron,
                Map.of("reason", "Second time round, not allowed")))).isEqualTo("ALREADY_IN_ERROR");
        assertThat(data(get("/api/v1/nursing/inpatients", meron)).get(0).get("patientId").asText())
                .as("an entry in error no longer counts").isNotEqualTo(septic.toString());
        UUID obs = UUID.fromString(id);
        assertThatThrownBy(() -> jdbc.update("UPDATE nursing_observations SET heart_rate = 70 WHERE id = ?", obs))
                .hasMessageContaining("kept as written");
        assertThatThrownBy(() -> jdbc.update("DELETE FROM nursing_observations WHERE id = ?", obs))
                .hasMessageContaining("kept as written");

        String event = jdbc.queryForObject("SELECT payload::text FROM outbox_event WHERE event_type = "
                + "'ObservationRecorded' AND aggregate_id = ?", String.class, obs);
        assertThat(event).contains("\"score\": 19").contains(septicStay.toString()).doesNotContain("39.4");
    }

    @Test
    @DisplayName("The medication record: this stay's orders, doses given or not, allergy and repeat checks, replays")
    void administration() {
        medicine("CEF1G", "Ceftriaxone 1 g injection", "CEPHALOSPORIN", false);
        medicine("AMOX500", "Amoxicillin 500 mg capsule", "PENICILLIN", false);
        UUID patient = PATIENTS.patient("ACTIVE", 58);
        Instant since = NOW.minus(Duration.ofDays(2));
        admitted(patient, since);
        UUID before = order(patient, "AMOX500", "Amoxicillin 500 mg capsule", "500 mg", since.minus(Duration.ofDays(5)), null);
        UUID ceftriaxone = order(patient, "CEF1G", "Ceftriaxone 1 g injection", "1 g", since.plusSeconds(3600), 5);
        UUID finished = order(patient, "AMOX500", "Amoxicillin 500 mg capsule", "500 mg", since.plusSeconds(600), 1);
        String base = "/api/v1/nursing/patients/" + patient;

        JsonNode mar = data(get(base + "/medications", meron));
        assertThat(mar).as("only this stay's active orders").hasSize(1);
        assertThat(mar.get(0).get("orderId").asText()).isEqualTo(ceftriaxone.toString());

        Map<String, Object> given = dose(ceftriaxone, "GIVEN", NOW.minusSeconds(120));
        JsonNode first = data(post(base + "/administrations", meron, given));
        assertThat(first.get("doseGiven").asText()).as("the ordered dose").isEqualTo("1 g");
        assertThat(first.get("status").asText()).isEqualTo("RECORDED");
        JsonNode replay = data(post(base + "/administrations", meron, given));
        assertThat(replay.get("id").asText()).as("an offline replay is the same dose").isEqualTo(first.get("id").asText());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM medication_administrations WHERE order_id = ?",
                Integer.class, ceftriaxone)).isEqualTo(1);
        assertThat(code(post(base + "/administrations", tsehay, given))).isEqualTo("IDEMPOTENCY_KEY_REUSED");

        assertThat(code(post(base + "/administrations", tsehay, dose(ceftriaxone, "GIVEN", NOW))))
                .isEqualTo("RECENTLY_GIVEN");
        Map<String, Object> again = dose(ceftriaxone, "GIVEN", NOW);
        again.put("repeatReason", "Doctor asked for a second loading dose");
        data(post(base + "/administrations", tsehay, again));

        assertThat(code(post(base + "/administrations", meron, dose(ceftriaxone, "NOT_GIVEN", NOW))))
                .isEqualTo("NOT_GIVEN_REASON_REQUIRED");
        Map<String, Object> refused = dose(ceftriaxone, "NOT_GIVEN", NOW);
        refused.put("notGivenReason", "REFUSED");
        assertThat(data(post(base + "/administrations", meron, refused)).get("doseGiven").isNull()).isTrue();

        assertThat(code(post(base + "/administrations", meron, dose(before, "GIVEN", NOW))))
                .as("ordered before this stay").isEqualTo("ORDER_NOT_ACTIVE");
        assertThat(code(post(base + "/administrations", meron, dose(finished, "GIVEN", NOW))))
                .as("its course has ended").isEqualTo("ORDER_NOT_ACTIVE");
        assertThat(code(post(base + "/administrations", meron, dose(ceftriaxone, "GIVEN", NOW.minus(Duration.ofHours(13))))))
                .isEqualTo("TIME_TOO_OLD");
        assertThat(post(base + "/administrations", abebe, dose(ceftriaxone, "GIVEN", NOW)).getStatusCode().value())
                .as("doctors order; nurses give").isEqualTo(403);

        // An allergy that blocks the class stops the dose, unless a reason is written.
        jdbc.update("""
                INSERT INTO patient_allergies (id, patient_id, organization_id, substance, substance_class, severity,
                    recorded_by) VALUES (?, ?, ?, 'Ceftriaxone', 'CEPHALOSPORIN', 'ANAPHYLAXIS', ?)""",
                UUID.randomUUID(), patient, org, meronId);
        assertThat(data(get(base + "/medications", meron)).get(0).get("allergyWarning").asText())
                .contains("cephalosporin");
        CLOCK.advance(Duration.ofHours(3));
        assertThat(code(post(base + "/administrations", meron, dose(ceftriaxone, "GIVEN", CLOCK.instant()))))
                .isEqualTo("ALLERGY_OVERRIDE_REQUIRED");
        Map<String, Object> override = dose(ceftriaxone, "GIVEN", CLOCK.instant());
        override.put("allergyOverride", "Desensitised under the allergist; doctor at bedside");
        assertThat(data(post(base + "/administrations", meron, override)).get("allergyOverride").asText())
                .startsWith("Desensitised");

        JsonNode line = data(get(base + "/medications", meron)).get(0);
        assertThat(line.get("administrations")).hasSize(4);
        String id = first.get("id").asText();
        data(post("/api/v1/nursing/administrations/" + id + "/entered-in-error", meron,
                Map.of("reason", "Charted against the wrong order")));
        UUID dose = UUID.fromString(id);
        assertThatThrownBy(() -> jdbc.update("UPDATE medication_administrations SET dose_given = '2 g' WHERE id = ?",
                dose)).hasMessageContaining("kept as written");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM outbox_event WHERE event_type = 'MedicationAdministered'",
                Integer.class)).isGreaterThanOrEqualTo(4);
    }

    @Test
    @DisplayName("A controlled medicine waits for a second nurse, signed in, within the hour")
    void controlled() {
        medicine("MORPH10", "Morphine sulfate 10 mg injection", "OPIOID", true);
        UUID patient = PATIENTS.patient("ACTIVE", 49);
        admitted(patient, NOW.minus(Duration.ofDays(1)));
        UUID morphine = order(patient, "MORPH10", "Morphine sulfate 10 mg injection", "5 mg", NOW.minusSeconds(7200), null);
        String base = "/api/v1/nursing/patients/" + patient;

        JsonNode given = data(post(base + "/administrations", meron, dose(morphine, "GIVEN", NOW)));
        assertThat(given.get("status").asText()).isEqualTo("AWAITING_WITNESS");
        String witness = "/api/v1/nursing/administrations/" + given.get("id").asText() + "/witness";
        assertThat(code(post(witness, meron, Map.of()))).isEqualTo("OWN_DOSE");
        JsonNode witnessed = data(post(witness, tsehay, Map.of()));
        assertThat(witnessed.get("status").asText()).isEqualTo("WITNESSED");
        assertThat(witnessed.get("witnessedByName").asText()).isEqualTo("Tsehay Bekele");
        assertThat(code(post(witness, tsehay, Map.of()))).isEqualTo("NOT_AWAITING_WITNESS");

        CLOCK.advance(Duration.ofHours(2));
        JsonNode late = data(post(base + "/administrations", meron, dose(morphine, "GIVEN", CLOCK.instant())));
        CLOCK.advance(Duration.ofMinutes(61));
        assertThat(code(post("/api/v1/nursing/administrations/" + late.get("id").asText() + "/witness", tsehay,
                Map.of()))).isEqualTo("WITNESS_TOO_LATE");
        UUID unwitnessed = UUID.fromString(late.get("id").asText());
        assertThatThrownBy(() -> jdbc.update("UPDATE medication_administrations SET status = 'RECORDED' WHERE id = ?",
                unwitnessed)).as("a controlled dose cannot be recorded without a witness").hasMessageContaining("chk_mar_controlled");
    }
}
