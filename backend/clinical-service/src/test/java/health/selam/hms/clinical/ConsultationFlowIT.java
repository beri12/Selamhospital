package health.selam.hms.clinical;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import health.selam.hms.clinical.imaging.ImagingProcedureConsumer;
import health.selam.hms.clinical.labtests.LabTestConsumer;
import health.selam.hms.clinical.medicines.MedicineConsumer;
import health.selam.hms.common.outbox.OutboxPublisher;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/** The doctor's consultation over HTTP: notes, diagnoses, signing, addenda and the rules around them. */
class ConsultationFlowIT extends ClinicalIT {

    @org.springframework.beans.factory.annotation.Autowired LabTestConsumer labTests;
    @org.springframework.beans.factory.annotation.Autowired ImagingProcedureConsumer imagingProcedures;
    @org.springframework.beans.factory.annotation.Autowired MedicineConsumer medicines;

    UUID dawitId;
    String dawit;       // the doctor at Bole
    String hanna;       // another doctor at Bole
    String meron;       // a nurse at Bole
    String piassaDoctor;

    @BeforeEach
    void staff() {
        dawitId = UUID.randomUUID();
        String[] doctorPermissions = {"triage.record", "encounter.document", "encounter.sign", "order.place", "queue.call",
                "prescription.write"};
        dawit = token(dawitId, "Dr Dawit Haile", bole, List.of(bole), "DOCTOR", doctorPermissions);
        hanna = token(UUID.randomUUID(), "Dr Hanna Girma", bole, List.of(bole), "DOCTOR", doctorPermissions);
        meron = token(UUID.randomUUID(), "Meron Tadesse", bole, List.of(bole), "NURSE", "triage.record",
                "encounter.document", "queue.call");
        piassaDoctor = token(UUID.randomUUID(), "Dr Tsion", piassa, List.of(piassa), "DOCTOR", doctorPermissions);
    }

    @Test
    @DisplayName("From the queue ticket to a signed consultation with an addendum; events carry identifiers only")
    void consultation() {
        UUID patient = attending(PATIENTS.patient("ACTIVE", 52), bole);
        UUID ticket = UUID.randomUUID();
        Map<String, Object> t = triage(patient, "ORANGE", "Chest tightness since this morning");
        t.put("ticketId", ticket);
        t.put("vitals", Map.of("pulse", 118, "systolic", 162, "diastolic", 98));
        data(post("/api/v1/triage", meron, t));

        ResponseEntity<String> opened = post("/api/v1/encounters", dawit, start(patient, ticket));
        assertThat(opened.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        JsonNode e = data(opened);
        String id = e.get("id").asText();
        assertThat(e.get("status").asText()).isEqualTo("IN_PROGRESS");
        assertThat(e.get("encounterType").asText()).isEqualTo("OUTPATIENT");
        assertThat(e.get("clinicianName").asText()).isEqualTo("Dr Dawit Haile");
        assertThat(e.get("triage").get("level").asText()).isEqualTo("ORANGE");
        assertThat(e.get("triage").get("vitals")).hasSize(3);

        // Pressing the button again, or another doctor opening the ticket, finds the same consultation.
        ResponseEntity<String> again = post("/api/v1/encounters", hanna, start(patient, ticket));
        assertThat(again.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(data(again).get("id").asText()).isEqualTo(id);

        // It is on the list of the doctor who opened it, still to sign, and on nobody else's.
        JsonNode mine = data(get("/api/v1/encounters/mine", dawit));
        assertThat(mine).hasSize(1);
        assertThat(mine.at("/0/patientId").asText()).isEqualTo(patient.toString());
        assertThat(mine.at("/0/status").asText()).isEqualTo("IN_PROGRESS");
        assertThat(data(get("/api/v1/encounters/mine", hanna))).isEmpty();
        assertThat(data(get("/api/v1/encounters/mine", piassaDoctor))).isEmpty();
        assertThat(get("/api/v1/encounters/mine", meron).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        // Sections are versioned; a save from a stale view is refused rather than lost.
        JsonNode v1 = section(data(saveNote(id, dawit, "HISTORY", "Tight chest since 06:00, no radiation.", null)), "HISTORY");
        assertThat(v1.get("version").asInt()).isEqualTo(1);
        assertThat(v1.get("authorName").asText()).isEqualTo("Dr Dawit Haile");
        JsonNode v2 = section(data(saveNote(id, dawit, "HISTORY",
                "Tight chest since 06:00, no radiation. Smoker, 20 pack-years.", v1.get("id").asText())), "HISTORY");
        assertThat(v2.get("version").asInt()).isEqualTo(2);
        assertThat(v2.get("supersedesId").asText()).isEqualTo(v1.get("id").asText());
        ResponseEntity<String> stale = saveNote(id, meron, "HISTORY", "Overwrites the doctor", v1.get("id").asText());
        assertThat(stale.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(code(stale)).isEqualTo("NOTE_CHANGED");
        assertThat(code(saveNote(id, meron, "HISTORY", "A second first version", null))).isEqualTo("NOTE_CHANGED");
        data(saveNote(id, meron, "NURSING", "ECG done at 08:20, given to the doctor.", null));
        assertThat(code(saveNote(id, dawit, "ADDENDUM", "Not while open", null))).isEqualTo("NOTE_SECTION_NOT_ALLOWED");
        JsonNode versions = data(get("/api/v1/encounters/" + id + "/notes?section=HISTORY", dawit));
        assertThat(versions).hasSize(2);
        assertThat(versions.get(0).get("version").asInt()).isEqualTo(2);

        // Vital signs taken in the room join the consultation, checked as in triage.
        JsonNode withVitals = data(post("/api/v1/encounters/" + id + "/vitals", dawit,
                Map.of("systolic", 150, "diastolic", 92)));
        assertThat(withVitals.get("vitals")).hasSize(2);
        assertThat(code(post("/api/v1/encounters/" + id + "/vitals", dawit, Map.of("systolic", 150))))
                .isEqualTo("BLOOD_PRESSURE_INCOMPLETE");

        // Diagnoses: one primary, codes shaped like the coding system, a mistake withdrawn rather than deleted.
        assertThat(code(diagnose(id, dawit, "ICD-11", "BA4Z", "Wrong code", "PRIMARY"))).isNull();
        JsonNode wrong = data(get("/api/v1/encounters/" + id, dawit)).get("diagnoses").get(0);
        assertThat(code(diagnose(id, dawit, "ICD-11", "BA00", "Essential hypertension", "PRIMARY")))
                .isEqualTo("PRIMARY_DIAGNOSIS_EXISTS");
        data(post("/api/v1/encounters/" + id + "/diagnoses/" + wrong.get("id").asText() + "/withdraw", dawit, null));
        data(diagnose(id, dawit, "ICD-11", "ba00", "Essential hypertension", "PRIMARY"));
        assertThat(code(diagnose(id, dawit, "ICD-11", "BA00", "Essential hypertension", "SECONDARY")))
                .isEqualTo("DIAGNOSIS_DUPLICATE");
        assertThat(code(diagnose(id, dawit, "ICD-11", "I10", "ICD-10 code under ICD-11", "SECONDARY")))
                .isEqualTo("DIAGNOSIS_CODE_SHAPE");
        JsonNode dx = data(diagnose(id, dawit, "ICD-10", "F17.2", "Nicotine dependence", "SECONDARY")).get("diagnoses");
        assertThat(dx).hasSize(3);
        assertThat(dx.get(0).get("code").asText()).isEqualTo("BA00");
        assertThat(dx.get(0).get("rank").asText()).isEqualTo("PRIMARY");
        assertThat(dx.get(2).get("code").asText()).isEqualTo("BA4Z");
        assertThat(dx.get(2).get("withdrawnAt").isNull()).isFalse();

        // Signing needs an explicit yes, and only the doctor who opened it signs.
        assertThat(code(post("/api/v1/encounters/" + id + "/sign", dawit, Map.of("confirmed", false))))
                .isEqualTo("SIGN_NOT_CONFIRMED");
        assertThat(post("/api/v1/encounters/" + id + "/sign", hanna, Map.of("confirmed", true)).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(post("/api/v1/encounters/" + id + "/sign", meron, Map.of("confirmed", true)).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        JsonNode signed = data(post("/api/v1/encounters/" + id + "/sign", dawit, Map.of("confirmed", true)));
        assertThat(signed.get("status").asText()).isEqualTo("SIGNED");
        assertThat(signed.get("signedByName").asText()).isEqualTo("Dr Dawit Haile");
        assertThat(signed.get("signedAt").asText()).isEqualTo(NOW.toString());

        // Signed means fixed: only addenda from here.
        assertThat(code(saveNote(id, dawit, "PLAN", "Too late", null))).isEqualTo("ENCOUNTER_SIGNED");
        assertThat(code(diagnose(id, dawit, "ICD-11", "1A00", "Too late", "SECONDARY"))).isEqualTo("ENCOUNTER_SIGNED");
        assertThat(code(post("/api/v1/encounters/" + id + "/sign", dawit, Map.of("confirmed", true))))
                .isEqualTo("ENCOUNTER_SIGNED");
        ResponseEntity<String> addendum = post("/api/v1/encounters/" + id + "/addenda", dawit,
                Map.of("content", "Troponin came back normal at 14:00."));
        assertThat(addendum.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        JsonNode after = data(addendum);
        assertThat(after.get("addenda")).hasSize(1);
        assertThat(after.get("notes")).hasSize(2);

        JsonNode history = data(get("/api/v1/encounters?patientId=" + patient, meron));
        assertThat(history).hasSize(1);
        assertThat(history.get(0).get("primaryDiagnosis").asText()).isEqualTo("BA00 Essential hypertension");

        List<Map<String, Object>> events = jdbc.queryForList("""
                SELECT event_type, payload::text AS payload FROM outbox_event
                WHERE aggregate_id = ?::uuid ORDER BY occurred_at, event_type""", id);
        assertThat(events).extracting(r -> r.get("event_type")).containsExactly("EncounterStarted", "EncounterSigned");
        for (Map<String, Object> event : events) {
            String payload = (String) event.get("payload");
            assertThat(payload).contains(patient.toString(), ticket.toString())
                    .doesNotContain("BA00", "Tight chest", "hypertension");
        }
    }

    @Test
    @DisplayName("Who may do what: nurses write notes but do not open, diagnose or sign; signing needs a primary diagnosis")
    void rules() {
        UUID patient = attending(PATIENTS.patient("ACTIVE", 30), bole);
        assertThat(post("/api/v1/encounters", meron, start(patient, null)).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(post("/api/v1/encounters", desk, start(patient, null)).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        String id = data(post("/api/v1/encounters", dawit, start(patient, null))).get("id").asText();
        assertThat(get("/api/v1/encounters/" + id, desk).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        // One open consultation per patient here.
        ResponseEntity<String> second = post("/api/v1/encounters", hanna, start(patient, UUID.randomUUID()));
        assertThat(second.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(code(second)).isEqualTo("ENCOUNTER_OPEN");

        assertThat(diagnose(id, meron, "ICD-11", "CA40.Z", "Pneumonia", "PRIMARY").getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(code(post("/api/v1/encounters/" + id + "/sign", dawit, Map.of("confirmed", true))))
                .isEqualTo("DIAGNOSIS_REQUIRED");
        data(diagnose(id, dawit, "ICD-11", "CA40.Z", "Pneumonia, unspecified", "SECONDARY"));
        assertThat(code(post("/api/v1/encounters/" + id + "/sign", dawit, Map.of("confirmed", true))))
                .as("a secondary diagnosis alone is not enough").isEqualTo("DIAGNOSIS_REQUIRED");
        assertThat(code(post("/api/v1/encounters/" + id + "/addenda", dawit, Map.of("content", "x"))))
                .isEqualTo("ENCOUNTER_NOT_SIGNED");

        // Cancelling needs a reason, keeps what was written, and frees the patient for a new consultation.
        assertThat(code(post("/api/v1/encounters/" + id + "/cancel", dawit, Map.of("reason", " "))))
                .isEqualTo("VALIDATION_FAILED");
        assertThat(post("/api/v1/encounters/" + id + "/cancel", hanna, Map.of("reason", "Mine now")).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        JsonNode cancelled = data(post("/api/v1/encounters/" + id + "/cancel", dawit,
                Map.of("reason", "Opened for the wrong patient")));
        assertThat(cancelled.get("status").asText()).isEqualTo("CANCELLED");
        assertThat(cancelled.get("diagnoses")).hasSize(1);
        assertThat(code(saveNote(id, dawit, "PLAN", "x", null))).isEqualTo("ENCOUNTER_CANCELLED");
        assertThat(post("/api/v1/encounters", hanna, start(patient, null)).getStatusCode())
                .isEqualTo(HttpStatus.CREATED);
    }

    @Test
    @DisplayName("The database itself refuses changes to what is signed, and deletion of any of it")
    void databaseGuards() {
        UUID patient = attending(PATIENTS.patient("ACTIVE", 45), bole);
        String id = data(post("/api/v1/encounters", dawit, start(patient, null))).get("id").asText();
        data(saveNote(id, dawit, "PLAN", "Review in two weeks", null));
        data(diagnose(id, dawit, "ICD-11", "BA00", "Essential hypertension", "PRIMARY"));
        assertThatThrownBy(() -> jdbc.update("DELETE FROM clinical_notes WHERE encounter_id = ?::uuid", id))
                .hasMessageContaining("append only");
        assertThatThrownBy(() -> jdbc.update("UPDATE clinical_notes SET content = 'x' WHERE encounter_id = ?::uuid", id))
                .hasMessageContaining("append only");
        assertThatThrownBy(() -> jdbc.update("UPDATE diagnoses SET diagnosis_code = 'BA01' WHERE encounter_id = ?::uuid", id))
                .hasMessageContaining("can only be withdrawn");
        assertThatThrownBy(() -> jdbc.update("DELETE FROM diagnoses WHERE encounter_id = ?::uuid", id))
                .hasMessageContaining("never deleted");

        data(post("/api/v1/encounters/" + id + "/sign", dawit, Map.of("confirmed", true)));
        assertThatThrownBy(() -> jdbc.update(
                "UPDATE encounters SET presenting_complaint = 'changed' WHERE id = ?::uuid", id))
                .hasMessageContaining("cannot change");
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO clinical_notes (id, encounter_id, organization_id, note_type, content, note_version,
                    author_id, ai_assisted, created_at)
                SELECT gen_random_uuid(), id, organization_id, 'PLAN', 'slipped in', 1, clinician_id, FALSE, NOW()
                FROM encounters WHERE id = ?::uuid""", id))
                .hasMessageContaining("takes addenda only");
        assertThatThrownBy(() -> jdbc.update("""
                UPDATE diagnoses SET withdrawn_at = NOW() WHERE encounter_id = ?::uuid""", id))
                .hasMessageContaining("cannot change");
        assertThatThrownBy(() -> jdbc.update("DELETE FROM encounters WHERE id = ?::uuid", id))
                .hasMessageContaining("never deleted");
    }

    @Test
    @DisplayName("Facilities, branch restrictions and the patient service are respected")
    void isolation() {
        UUID patient = attending(PATIENTS.patient("ACTIVE", 60), bole);
        UUID ticket = UUID.randomUUID();
        String id = data(post("/api/v1/encounters", dawit, start(patient, ticket))).get("id").asText();

        assertThat(code(get("/api/v1/encounters/" + id, piassaDoctor))).isEqualTo("ENCOUNTER_NOT_FOUND");
        assertThat(code(saveNote(id, piassaDoctor, "PLAN", "x", null))).isEqualTo("ENCOUNTER_NOT_FOUND");
        assertThat(code(get("/api/v1/encounters?patientId=" + patient, piassaDoctor)))
                .as("not attending Piassa, so not in its care team").isEqualTo("CARE_RELATIONSHIP_REQUIRED");
        assertThat(code(post("/api/v1/encounters", piassaDoctor, start(patient, ticket))))
                .isEqualTo("ENCOUNTER_NOT_FOUND");
        assertThat(code(post("/api/v1/encounters", dawit, start(attending(PATIENTS.patient("ACTIVE", 20), bole), ticket))))
                .isEqualTo("TICKET_OTHER_PATIENT");

        UUID restricted = PATIENTS.atAnotherBranch();
        assertThat(post("/api/v1/encounters", dawit, start(restricted, null)).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(code(post("/api/v1/encounters", dawit, start(PATIENTS.patient("DECEASED", 70), null))))
                .isEqualTo("PATIENT_DECEASED");

        PATIENTS.down = true;
        assertThat(post("/api/v1/encounters", dawit, start(attending(PATIENTS.patient("ACTIVE", 33), bole), null)).getStatusCode())
                .isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(get("/api/v1/encounters/" + id, dawit).getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        PATIENTS.down = false;
        assertThat(PATIENTS.lastAuthorization).isEqualTo("Bearer " + dawit);
    }

    @Test
    @DisplayName("Orders come from an open consultation, by those who may order; laboratory tests from its catalogue")
    void orders() throws Exception {
        UUID fbc = UUID.randomUUID();
        labTest(fbc, "FBC", "Full blood count", true, 3);
        labTest(fbc, "FBC", "Old name", false, 2); // an older version arriving late changes nothing
        labTest(UUID.randomUUID(), "ESR", "ESR", false, 0);
        UUID patient = attending(PATIENTS.patient("ACTIVE", 38), bole);
        String id = data(post("/api/v1/encounters", dawit, start(patient, null))).get("id").asText();
        assertThat(code(post("/api/v1/encounters/" + id + "/orders", dawit, Map.of("orderType", "LABORATORY",
                "itemCode", "NOPE", "itemName", "Something", "priority", "ROUTINE")))).isEqualTo("LAB_TEST_UNKNOWN");
        assertThat(code(post("/api/v1/encounters/" + id + "/orders", dawit, Map.of("orderType", "LABORATORY",
                "itemCode", "ESR", "itemName", "ESR", "priority", "ROUTINE")))).isEqualTo("LAB_TEST_INACTIVE");
        Map<String, Object> order = Map.of("orderType", "LABORATORY", "itemCode", "FBC", "itemName", "FBC please",
                "priority", "ROUTINE");
        ResponseEntity<String> placed = post("/api/v1/encounters/" + id + "/orders", dawit, order);
        assertThat(placed.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(data(placed).get("itemName").asText()).isEqualTo("Full blood count");
        JsonNode event = json.readTree(jdbc.queryForObject("""
                SELECT payload::text FROM outbox_event WHERE event_type = 'OrderPlaced' AND aggregate_id = ?
                AND event_version = 2""", String.class, UUID.fromString(id)));
        assertThat(event.get("orderedBy").asText()).isEqualTo(dawitId.toString());
        assertThat(event.get("orderedByName").asText()).isEqualTo("Dr Dawit Haile");
        assertThat(event.get("orderedAt").asText()).isEqualTo(NOW.toString());
        assertThat(event.get("itemCode").asText()).isEqualTo("FBC");
        assertThat(post("/api/v1/encounters/" + id + "/orders", meron, order).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(code(post("/api/v1/encounters/" + id + "/orders", piassaDoctor, order)))
                .isEqualTo("ENCOUNTER_NOT_FOUND");
        assertThat(data(get("/api/v1/encounters/" + id + "/orders", meron))).hasSize(1);

        // Several tests at once: all or none, each carrying the indication and the note.
        labTest(UUID.randomUUID(), "CRP", "C-reactive protein", true, 0);
        String several = "/api/v1/encounters/" + id + "/orders/laboratory";
        assertThat(code(post(several, dawit, Map.of("testCodes", List.of("CRP", "ESR"), "priority", "URGENT"))))
                .isEqualTo("LAB_TEST_INACTIVE");
        assertThat(code(post(several, dawit, Map.of("testCodes", List.of("CRP", "CRP"), "priority", "URGENT"))))
                .isEqualTo("TEST_REPEATED");
        assertThat(post(several, meron, Map.of("testCodes", List.of("CRP"), "priority", "URGENT")).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(data(get("/api/v1/encounters/" + id + "/orders", meron))).hasSize(1);
        assertThat(data(post(several, dawit, Map.of("testCodes", List.of("CRP", "FBC"), "priority", "URGENT",
                "clinicalIndication", "Fever for five days", "instructions", " ")))).hasSize(2);
        JsonNode crp = json.readTree(jdbc.queryForObject("""
                SELECT payload::text FROM outbox_event WHERE event_type = 'OrderPlaced' AND aggregate_id = ?
                AND payload->>'itemCode' = 'CRP'""", String.class, UUID.fromString(id)));
        assertThat(crp.get("clinicalIndication").asText()).isEqualTo("Fever for five days");
        assertThat(crp.get("instructions").isNull()).isTrue();
        assertThat(crp.get("itemName").asText()).isEqualTo("C-reactive protein");

        data(diagnose(id, dawit, "ICD-11", "BA00", "Essential hypertension", "PRIMARY"));
        data(post("/api/v1/encounters/" + id + "/sign", dawit, Map.of("confirmed", true)));
        assertThat(code(post("/api/v1/encounters/" + id + "/orders", dawit, order))).isEqualTo("ENCOUNTER_CLOSED");
    }

    @Test
    @DisplayName("Imaging orders name an examination from radiology's catalogue, by its name there")
    void imagingOrders() throws Exception {
        UUID ct = UUID.randomUUID();
        imagingProcedure(ct, "CT-HEAD-C", "CT head with contrast", true, 2);
        imagingProcedure(ct, "CT-HEAD-C", "Old name", false, 1); // an older version arriving late changes nothing
        imagingProcedure(UUID.randomUUID(), "MR-OLD", "MRI, retired", false, 0);
        UUID patient = attending(PATIENTS.patient("ACTIVE", 61), bole);
        String id = data(post("/api/v1/encounters", dawit, start(patient, null))).get("id").asText();
        String orders = "/api/v1/encounters/" + id + "/orders";
        assertThat(code(post(orders, dawit, Map.of("orderType", "IMAGING", "itemCode", "XR-NONE", "itemName", "X-ray",
                "priority", "ROUTINE")))).isEqualTo("IMAGING_PROCEDURE_UNKNOWN");
        assertThat(code(post(orders, dawit, Map.of("orderType", "IMAGING", "itemCode", "MR-OLD", "itemName", "MRI",
                "priority", "ROUTINE")))).isEqualTo("IMAGING_PROCEDURE_INACTIVE");
        JsonNode placed = data(post(orders, dawit, Map.of("orderType", "IMAGING", "itemCode", "CT-HEAD-C",
                "itemName", "CT brain", "priority", "URGENT", "instructions", "Sudden headache; exclude bleed")));
        assertThat(placed.get("itemName").asText()).isEqualTo("CT head with contrast");
        JsonNode event = json.readTree(jdbc.queryForObject("""
                SELECT payload::text FROM outbox_event WHERE event_type = 'OrderPlaced' AND aggregate_id = ?
                AND event_version = 2""", String.class, UUID.fromString(id)));
        assertThat(event.get("orderType").asText()).isEqualTo("IMAGING");
        assertThat(event.get("itemCode").asText()).isEqualTo("CT-HEAD-C");
        assertThat(event.get("priority").asText()).isEqualTo("URGENT");
        assertThat(event.get("instructions").asText()).isEqualTo("Sudden headache; exclude bleed");
    }

    @Test
    @DisplayName("Medication orders: from the formulary, with dose and quantity, by prescribers, allergy checked by class")
    void medicationOrders() throws Exception {
        medicine(UUID.randomUUID(), "AMOX500", "Amoxicillin 500 mg capsule", "PENICILLIN", true, 1);
        medicine(UUID.randomUUID(), "CEF1G", "Ceftriaxone 1 g injection", "CEPHALOSPORIN", true, 1);
        medicine(UUID.randomUUID(), "OLD", "Old tonic", null, false, 4);
        // Named so the built-in list would not know it: the formulary's class is what matches.
        medicine(UUID.randomUUID(), "PENV", "Phenoxymethylpenicillin 250 mg tablet", "PENICILLIN", true, 1);
        UUID patient = attending(PATIENTS.patient("ACTIVE", 38), bole);
        jdbc.update("""
                INSERT INTO patient_allergies (id, patient_id, organization_id, substance, substance_class, severity,
                    recorded_by) VALUES (?, ?, ?, 'Penicillin', 'PENICILLIN', 'ANAPHYLAXIS', ?)""",
                UUID.randomUUID(), patient, org, dawitId);
        String id = data(post("/api/v1/encounters", dawit, start(patient, null))).get("id").asText();
        String orders = "/api/v1/encounters/" + id + "/orders";

        assertThat(code(post(orders, dawit, medication("NOPE", null)))).isEqualTo("MEDICINE_UNKNOWN");
        assertThat(code(post(orders, dawit, medication("OLD", null)))).isEqualTo("MEDICINE_INACTIVE");
        Map<String, Object> noDose = medication("CEF1G", null);
        noDose.remove("dose");
        assertThat(code(post(orders, dawit, noDose))).isEqualTo("MEDICATION_DETAILS_REQUIRED");
        String nurseLike = token(UUID.randomUUID(), "Dr Without Rx", bole, List.of(bole), "DOCTOR", "order.place",
                "encounter.document");
        assertThat(post(orders, nurseLike, medication("CEF1G", null)).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        assertThat(code(post(orders, dawit, medication("PENV", null)))).isEqualTo("PRESCRIBING_BLOCKED");
        JsonNode cross = data(post(orders, dawit, medication("CEF1G", null)));
        assertThat(cross.get("itemName").asText()).isEqualTo("Ceftriaxone 1 g injection");
        assertThat(cross.get("warning").asText()).contains("cross react");
        assertThat(cross.get("quantity").decimalValue()).isEqualByComparingTo("21");
        JsonNode overridden = data(post(orders, dawit, medication("AMOX500", "Tolerated amoxicillin in 2025, documented")));
        assertThat(overridden.get("safetyOverrideReason").asText()).startsWith("Tolerated");

        JsonNode event = json.readTree(jdbc.queryForObject("""
                SELECT payload::text FROM outbox_event WHERE event_type = 'OrderPlaced' AND aggregate_id = ?
                AND payload->>'itemCode' = 'AMOX500'""", String.class, UUID.fromString(id)));
        assertThat(event.get("orderType").asText()).isEqualTo("MEDICATION");
        assertThat(event.get("itemName").asText()).isEqualTo("Amoxicillin 500 mg capsule");
        assertThat(event.get("dose").asText()).isEqualTo("1 capsule");
        assertThat(event.get("frequency").asText()).isEqualTo("Three times a day");
        assertThat(event.get("durationDays").asText()).isEqualTo("7");
        assertThat(event.get("quantity").asText()).isEqualTo("21");
        assertThat(event.get("safetyOverrideReason").asText()).startsWith("Tolerated");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM clinical_orders WHERE encounter_id = ?", Integer.class,
                UUID.fromString(id))).isEqualTo(2);
    }

    static Map<String, Object> medication(String code, String override) {
        Map<String, Object> m = new HashMap<>();
        m.put("orderType", "MEDICATION");
        m.put("itemCode", code);
        m.put("itemName", code);
        m.put("priority", "ROUTINE");
        m.put("dose", "1 capsule");
        m.put("route", "ORAL");
        m.put("frequency", "Three times a day");
        m.put("durationDays", 7);
        m.put("quantity", "21");
        m.put("safetyOverrideReason", override);
        return m;
    }

    /** MedicineChanged as the pharmacy publishes it, through the consumer. */
    void medicine(UUID id, String code, String name, String drugClass, boolean active, long version) throws Exception {
        Map<String, Object> payload = new HashMap<>();
        payload.put("medicineId", id.toString());
        payload.put("organizationId", org.toString());
        payload.put("code", code);
        payload.put("name", name);
        payload.put("unitOfIssue", "CAPSULE");
        payload.put("drugClass", drugClass);
        payload.put("controlled", false);
        payload.put("active", active);
        payload.put("version", version);
        ConsumerRecord<String, String> r = new ConsumerRecord<>("selam.medicine", 0, 0, id.toString(),
                json.writeValueAsString(payload));
        r.headers().add(OutboxPublisher.EVENT_TYPE, "MedicineChanged".getBytes(StandardCharsets.UTF_8));
        r.headers().add(OutboxPublisher.EVENT_VERSION, "1".getBytes(StandardCharsets.UTF_8));
        r.headers().add(OutboxPublisher.OCCURRED_AT, NOW.toString().getBytes(StandardCharsets.UTF_8));
        medicines.onMedicine(r);
    }

    /** LabTestChanged as the laboratory publishes it, through the consumer. */
    void labTest(UUID testId, String code, String name, boolean active, long version) throws Exception {
        Map<String, Object> payload = new HashMap<>();
        payload.put("testId", testId.toString());
        payload.put("organizationId", org.toString());
        payload.put("code", code);
        payload.put("name", name);
        payload.put("specimenType", "EDTA whole blood");
        payload.put("active", active);
        payload.put("version", version);
        ConsumerRecord<String, String> r = new ConsumerRecord<>("selam.lab-test", 0, 0, testId.toString(),
                json.writeValueAsString(payload));
        r.headers().add(OutboxPublisher.EVENT_TYPE, "LabTestChanged".getBytes(StandardCharsets.UTF_8));
        r.headers().add(OutboxPublisher.EVENT_VERSION, "1".getBytes(StandardCharsets.UTF_8));
        r.headers().add(OutboxPublisher.OCCURRED_AT, NOW.toString().getBytes(StandardCharsets.UTF_8));
        labTests.onLabTest(r);
    }

    /** ImagingProcedureChanged as radiology publishes it, through the consumer. */
    void imagingProcedure(UUID procedureId, String code, String name, boolean active, long version) throws Exception {
        Map<String, Object> payload = new HashMap<>();
        payload.put("procedureId", procedureId.toString());
        payload.put("organizationId", org.toString());
        payload.put("code", code);
        payload.put("name", name);
        payload.put("modality", "CT");
        payload.put("contrast", "REQUIRED");
        payload.put("active", active);
        payload.put("version", version);
        ConsumerRecord<String, String> r = new ConsumerRecord<>("selam.imaging-procedure", 0, 0,
                procedureId.toString(), json.writeValueAsString(payload));
        r.headers().add(OutboxPublisher.EVENT_TYPE, "ImagingProcedureChanged".getBytes(StandardCharsets.UTF_8));
        r.headers().add(OutboxPublisher.EVENT_VERSION, "1".getBytes(StandardCharsets.UTF_8));
        r.headers().add(OutboxPublisher.OCCURRED_AT, NOW.toString().getBytes(StandardCharsets.UTF_8));
        imagingProcedures.onProcedure(r);
    }

    static Map<String, Object> start(UUID patient, UUID ticket) {
        Map<String, Object> body = new HashMap<>();
        body.put("patientId", patient);
        body.put("ticketId", ticket);
        return body;
    }

    ResponseEntity<String> saveNote(String id, String token, String section, String content, String replaces) {
        Map<String, Object> body = new HashMap<>();
        body.put("section", section);
        body.put("content", content);
        body.put("replaces", replaces);
        return exchange(HttpMethod.PUT, "/api/v1/encounters/" + id + "/notes", token, body);
    }

    ResponseEntity<String> diagnose(String id, String token, String system, String code, String name, String rank) {
        return post("/api/v1/encounters/" + id + "/diagnoses", token,
                Map.of("codingSystem", system, "code", code, "name", name, "rank", rank));
    }

    static JsonNode section(JsonNode encounter, String section) {
        for (JsonNode n : encounter.get("notes")) {
            if (n.get("section").asText().equals(section)) {
                return n;
            }
        }
        throw new AssertionError("No " + section + " in " + encounter);
    }
}
