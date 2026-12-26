package health.selam.hms.radiology;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class RadiologyFlowIT extends RadiologyIT {

    static final String EXAMS = "/api/v1/radiology/exams/";

    @Test
    @DisplayName("The catalogue: radiologists and administrators keep it, changes are versioned and published")
    void catalogue() {
        Map<String, Object> ct = procedure("CT-HEAD-C", "CT head with contrast", "CT", "REQUIRED");
        assertThat(post("/api/v1/radiology/procedures", doctor, ct).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(post("/api/v1/radiology/procedures", radiographer, ct).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        JsonNode p = data(post("/api/v1/radiology/procedures", radiologist, ct));
        assertThat(p.get("version").asLong()).isZero();
        assertThat(code(post("/api/v1/radiology/procedures", radiologist, ct))).isEqualTo("PROCEDURE_CODE_TAKEN");
        assertThat(post("/api/v1/radiology/procedures", admin, procedure("XR-CHEST", "Chest X-ray", "DX", "NONE"))
                .getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(code(post("/api/v1/radiology/procedures", admin, procedure("XX", "Odd", "XRAY", "NONE"))))
                .isEqualTo("MODALITY_UNKNOWN");
        assertThat(code(post("/api/v1/radiology/procedures", admin, procedure("YY", "Odd", "CT", "MAYBE"))))
                .isEqualTo("VALIDATION_FAILED");

        // A doctor reads it to order from.
        assertThat(data(get("/api/v1/radiology/procedures?activeOnly=true", doctor))).hasSize(2);

        Map<String, Object> change = procedure("CT-HEAD-C", "CT brain with contrast", "CT", "REQUIRED");
        change.put("version", 0);
        String path = "/api/v1/radiology/procedures/" + p.get("id").asText();
        assertThat(data(put(path, radiologist, change)).get("version").asLong()).isEqualTo(1);
        assertThat(code(put(path, radiologist2, change))).isEqualTo("PROCEDURE_CHANGED");
        change.put("code", "CT-BRAIN");
        change.put("version", 1);
        assertThat(code(put(path, radiologist, change))).isEqualTo("PROCEDURE_CODE_FIXED");

        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM outbox_event WHERE aggregate_type = 'imaging-procedure'
                AND event_type = 'ImagingProcedureChanged' AND aggregate_id = ?""", Integer.class,
                UUID.fromString(p.get("id").asText()))).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT payload->>'name' FROM outbox_event WHERE aggregate_id = ? "
                + "ORDER BY occurred_at DESC LIMIT 1", String.class, UUID.fromString(p.get("id").asText())))
                .isEqualTo("CT brain with contrast");
    }

    @Test
    @DisplayName("Order to report: book with an accession number, confirm identity, contrast, scan, sign, review")
    void workflow() {
        define("CT-HEAD-C", "CT", "REQUIRED");
        UUID patient = PATIENTS.patient("ACTIVE", "FEMALE", 54);
        UUID id = order(patient, "CT-HEAD-C", "ROUTINE");
        UUID stat = order(patient, "CT-HEAD-C", "STAT");
        assertThat(data(get("/api/v1/radiology/worklist?stage=requested", radiographer)))
                .extracting(r -> r.get("id").asText()).containsExactly(stat.toString(), id.toString());
        assertThat(get("/api/v1/radiology/worklist?stage=requested", doctor).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(get("/api/v1/radiology/worklist?stage=to-report", radiographer).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);

        // Booking gives the accession number: facility code, year in Addis Ababa, the count.
        assertThat(post(EXAMS + id + "/schedule", doctor, Map.of("scheduledAt", NOW.toString(), "room", "CT 1"))
                .getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        JsonNode booked = schedule(id, radiographer);
        assertThat(booked.get("status").asText()).isEqualTo("SCHEDULED");
        assertThat(booked.get("accessionNumber").asText()).isEqualTo("BOLE27000001");
        assertThat(booked.get("clinicalQuestion").asText()).isEqualTo("Fall from height; exclude fracture");
        assertThat(booked.get("pacsConnected").asBoolean()).isFalse();
        assertThat(booked.get("scheduledByName").asText()).isEqualTo("Hana Tesfaye");
        assertThat(code(post(EXAMS + id + "/schedule", radiographer,
                Map.of("scheduledAt", NOW.plus(Duration.ofDays(200)).toString(), "room", "CT 1"))))
                .isEqualTo("SCHEDULE_OUT_OF_RANGE");
        // Moving the booking keeps the number.
        JsonNode moved = data(post(EXAMS + id + "/schedule", radiographer,
                Map.of("scheduledAt", NOW.plus(Duration.ofHours(3)).toString(), "room", "CT 2")));
        assertThat(moved.get("accessionNumber").asText()).isEqualTo("BOLE27000001");
        assertThat(moved.get("room").asText()).isEqualTo("CT 2");
        assertThat(schedule(stat, radiographer).get("accessionNumber").asText()).isEqualTo("BOLE27000002");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM outbox_event WHERE aggregate_id = ? "
                + "AND event_type = 'ImagingExamScheduled'", Integer.class, id)).isEqualTo(2);

        // The scan needs the patient here, with identity checked against the record.
        assertThat(code(post(EXAMS + id + "/start", radiographer, null))).isEqualTo("NOT_ARRIVED");
        assertThat(code(post(EXAMS + id + "/arrive", radiographer, Map.of("identityConfirmed", false))))
                .isEqualTo("VALIDATION_FAILED");
        JsonNode arrived = data(post(EXAMS + id + "/arrive", radiographer, Map.of("identityConfirmed", true)));
        assertThat(arrived.get("arrivedByName").asText()).isEqualTo("Hana Tesfaye");
        data(post(EXAMS + id + "/start", radiographer, null));

        // Contrast: needed before completing; a reaction needs a description.
        assertThat(code(post(EXAMS + id + "/complete", radiographer, null))).isEqualTo("CONTRAST_NOT_RECORDED");
        assertThat(code(post(EXAMS + id + "/contrast", radiographer, contrast("MILD", null))))
                .isEqualTo("REACTION_NOTES");
        JsonNode given = data(post(EXAMS + id + "/contrast", radiographer,
                contrast("MILD", "Urticaria on the forearm; chlorphenamine 10 mg IV, settled.")));
        assertThat(given.at("/contrast/0/agent").asText()).isEqualTo("Iohexol 350");
        assertThat(given.at("/contrast/0/reaction").asText()).isEqualTo("MILD");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM outbox_event WHERE aggregate_id = ? "
                + "AND event_type = 'ContrastReactionRecorded'", Integer.class, id)).isEqualTo(1);
        assertThat(code(post(EXAMS + id + "/cancel", radiographer, Map.of("reason", "Patient could not lie still"))))
                .isEqualTo("NOT_CANCELLABLE");
        JsonNode done = data(post(EXAMS + id + "/complete", radiographer, null));
        assertThat(done.get("status").asText()).isEqualTo("COMPLETED");
        assertThat(data(get("/api/v1/radiology/worklist?stage=to-report", radiologist)))
                .extracting(r -> r.get("id").asText()).containsExactly(id.toString());

        // The report: radiologists only; drafts are theirs to see.
        assertThat(put(EXAMS + id + "/report", radiographer, draft(null, "Normal", null)).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        JsonNode drafted = data(put(EXAMS + id + "/report", radiologist,
                draft("No haemorrhage. No mass.", "No acute intracranial abnormality.", null)));
        assertThat(drafted.at("/reports/0/status").asText()).isEqualTo("DRAFT");
        assertThat(code(put(EXAMS + id + "/report", radiologist2, draft(null, "Again", null))))
                .isEqualTo("REPORT_CHANGED");
        JsonNode second = data(put(EXAMS + id + "/report", radiologist2,
                draft("No haemorrhage. No mass. Ventricles normal.", "No acute intracranial abnormality.", 0L)));
        assertThat(second.at("/reports/0/version").asLong()).isEqualTo(1);
        assertThat(data(get(EXAMS + id, doctor)).get("reports")).isEmpty();
        assertThat(data(get("/api/v1/radiology/worklist?stage=to-report", radiologist)).get(0)
                .get("draftStarted").asBoolean()).isTrue();

        // Signing the version read; then it is fixed.
        assertThat(code(post(EXAMS + id + "/report/sign", radiologist, Map.of("version", 0)))).isEqualTo("REPORT_CHANGED");
        CLOCK.advance(Duration.ofMinutes(40));
        JsonNode signed = data(post(EXAMS + id + "/report/sign", radiologist, Map.of("version", 1)));
        assertThat(signed.get("status").asText()).isEqualTo("REPORTED");
        assertThat(signed.at("/reports/0/status").asText()).isEqualTo("SIGNED");
        assertThat(signed.at("/reports/0/authorName").asText()).isEqualTo("Dr Meron Asfaw");
        assertThat(code(put(EXAMS + id + "/report", radiologist, draft(null, "Changed", 2L))))
                .isEqualTo("NOT_REPORTABLE");
        assertThat(jdbc.queryForObject("SELECT payload->>'accessionNumber' FROM outbox_event WHERE aggregate_id = ? "
                + "AND event_type = 'ImagingReportSigned'", String.class, id)).isEqualTo("BOLE27000001");
        assertThat(jdbc.queryForObject("SELECT (payload->'impression') IS NOT NULL FROM outbox_event WHERE aggregate_id = ? "
                + "AND event_type = 'ImagingReportSigned'", Boolean.class, id)).isFalse();

        // The doctor reads and reviews; an addendum asks for another look.
        JsonNode seen = data(get(EXAMS + id, doctor));
        assertThat(seen.at("/reports/0/impression").asText()).isEqualTo("No acute intracranial abnormality.");
        assertThat(seen.get("awaitingReview").asBoolean()).isTrue();
        assertThat(post(EXAMS + id + "/review", radiologist, null).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        JsonNode reviewed = data(post(EXAMS + id + "/review", doctor, null));
        assertThat(reviewed.get("awaitingReview").asBoolean()).isFalse();
        assertThat(reviewed.get("reviewedByName").asText()).isEqualTo("Abebe Kebede");

        CLOCK.advance(Duration.ofMinutes(5));
        JsonNode added = data(post(EXAMS + id + "/addenda", radiologist2,
                Map.of("text", "On review, a small old lacunar infarct in the left basal ganglia.")));
        assertThat(added.get("reports")).hasSize(2);
        assertThat(added.at("/reports/1/kind").asText()).isEqualTo("ADDENDUM");
        assertThat(added.at("/reports/0/impression").asText()).isEqualTo("No acute intracranial abnormality.");
        assertThat(data(get(EXAMS + id, doctor)).get("awaitingReview").asBoolean()).isTrue();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM outbox_event WHERE aggregate_id = ? "
                + "AND event_type = 'ImagingReportSigned'", Integer.class, id)).isEqualTo(2);

        // The doctor's view of the encounter and the patient.
        UUID encounter = UUID.fromString(seen.get("encounterId").asText());
        assertThat(data(get("/api/v1/radiology/exams?encounterId=" + encounter, doctor))).hasSize(1);
        assertThat(data(get("/api/v1/radiology/exams?patientId=" + patient, nurse))).hasSize(2);
        assertThat(code(get("/api/v1/radiology/exams", doctor))).isEqualTo("ONE_FILTER");
    }

    @Test
    @DisplayName("Orders radiology cannot do are kept as refused with the reason; a repeat arrival is ignored")
    void refused() {
        UUID patient = PATIENTS.patient("ACTIVE", "MALE", 40);
        UUID unknown = order(patient, "MRI-KNEE", "ROUTINE");
        JsonNode u = data(get(EXAMS + unknown, doctor));
        assertThat(u.get("status").asText()).isEqualTo("REFUSED");
        assertThat(u.get("refusedReason").asText()).contains("MRI-KNEE");

        JsonNode p = define("US-ABD", "US", "NONE");
        Map<String, Object> off = procedure("US-ABD", "US-ABD exam", "US", "NONE");
        off.put("active", false);
        off.put("version", 0);
        data(put("/api/v1/radiology/procedures/" + p.get("id").asText(), radiologist, off));
        UUID inactive = order(patient, "US-ABD", "ROUTINE");
        assertThat(data(get(EXAMS + inactive, doctor)).get("refusedReason").asText()).contains("not offered");
        assertThat(code(post(EXAMS + inactive + "/schedule", radiographer,
                Map.of("scheduledAt", NOW.toString(), "room", "US 1")))).isEqualTo("NOT_SCHEDULABLE");

        UUID clinical = jdbc.queryForObject("SELECT clinical_order_id FROM imaging_exams WHERE id = ?", UUID.class,
                inactive);
        exams.receive(new health.selam.hms.radiology.exams.ExamDtos.IncomingOrder(clinical, UUID.randomUUID(), org,
                bole, patient, "US-ABD", "ROUTINE", doctorId, "Abebe Kebede", NOW, null));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM imaging_exams WHERE clinical_order_id = ?",
                Integer.class, clinical)).isEqualTo(1);
    }

    @Test
    @DisplayName("Cancelling before the scan, with a reason; no contrast on a plain exam; other branches see nothing")
    void cancelContrastAndBranches() {
        define("XR-CHEST", "DX", "NONE");
        UUID patient = PATIENTS.patient("ACTIVE", "FEMALE", 30);
        UUID id = order(patient, "XR-CHEST", "URGENT");
        assertThat(code(post(EXAMS + id + "/cancel", doctor, Map.of("reason", "short")))).isEqualTo("VALIDATION_FAILED");
        JsonNode cancelled = data(post(EXAMS + id + "/cancel", doctor,
                Map.of("reason", "Ordered on the wrong patient's encounter")));
        assertThat(cancelled.get("status").asText()).isEqualTo("CANCELLED");
        assertThat(jdbc.queryForObject("SELECT payload->>'reason' FROM outbox_event WHERE aggregate_id = ? "
                + "AND event_type = 'ImagingExamCancelled'", String.class, id))
                .isEqualTo("Ordered on the wrong patient's encounter");

        UUID plain = order(patient, "XR-CHEST", "ROUTINE");
        schedule(plain, radiographer);
        data(post(EXAMS + plain + "/arrive", radiographer, Map.of("identityConfirmed", true)));
        assertThat(code(post(EXAMS + plain + "/contrast", radiographer, contrast("NONE", null))))
                .isEqualTo("NO_CONTRAST");
        data(post(EXAMS + plain + "/start", radiographer, null));
        assertThat(data(post(EXAMS + plain + "/complete", radiographer, null)).get("status").asText())
                .isEqualTo("COMPLETED");

        // Another branch: the exam is not there; a patient this user may not open is refused.
        assertThat(get(EXAMS + plain, piassaGrapher).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(data(get("/api/v1/radiology/worklist?stage=to-report", radiologist))).hasSize(1);
        UUID elsewhere = order(PATIENTS.atAnotherBranch(), "XR-CHEST", "ROUTINE");
        assertThat(post(EXAMS + elsewhere + "/schedule", radiographer,
                Map.of("scheduledAt", NOW.toString(), "room", "XR 1")).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(jdbc.queryForObject("SELECT accession_number FROM imaging_exams WHERE id = ?", String.class,
                elsewhere)).isNull();
    }
}
