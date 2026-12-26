package health.selam.hms.radiology;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;

/**
 * The exam against a real Orthanc, the PACS this project ships: the worklist
 * entry the scanner reads, and the images found by accession number. Images
 * are made with Orthanc's own create-dicom call, standing in for a scanner.
 */
class PacsIT extends RadiologyIT {

    /** Orthanc 1.13.1 with the worklists plugin 1.0.0 and DICOMweb, as checked by hand on 26 December 2026. */
    static final String ORTHANC_IMAGE =
            "orthancteam/orthanc@sha256:50c85939a9b4f5755d09f298e54cba420ec208cd21a5d95e1cb8adc76f181d86";

    @SuppressWarnings("resource")
    static final GenericContainer<?> orthanc = new GenericContainer<>(ORTHANC_IMAGE)
            .withEnv("WORKLISTS_PLUGIN_ENABLED", "true")
            .withEnv("DICOM_WEB_PLUGIN_ENABLED", "true")
            .withEnv("ORTHANC__AUTHENTICATION_ENABLED", "false")
            .withEnv("ORTHANC__WORKLISTS__SAVE_IN_ORTHANC_DATABASE", "true")
            .withExposedPorts(8042)
            .waitingFor(Wait.forHttp("/system").forPort(8042).withStartupTimeout(Duration.ofMinutes(3)));

    static {
        orthanc.start();
    }

    @DynamicPropertySource
    static void pacs(DynamicPropertyRegistry registry) {
        registry.add("selam.radiology.pacs.dicomweb-url", () -> base() + "/dicom-web");
        registry.add("selam.radiology.pacs.worklist", () -> "orthanc");
        registry.add("selam.radiology.pacs.orthanc-url", PacsIT::base);
        registry.add("selam.radiology.pacs.viewer-url", () -> "http://viewer.test/ohif/viewer?StudyInstanceUIDs={studyInstanceUid}");
    }

    static String base() {
        return "http://" + orthanc.getHost() + ":" + orthanc.getMappedPort(8042);
    }

    static final String EXAMS = "/api/v1/radiology/exams/";
    final HttpClient client = HttpClient.newHttpClient();

    /** Each test's facility is coded BOLE, so its accession numbers start again: the PACS starts empty too. */
    @BeforeEach
    void emptyPacsAndCatalogue() throws Exception {
        for (JsonNode w : orthancGet("/worklists")) {
            delete("/worklists/" + w.get("ID").asText());
        }
        for (JsonNode study : orthancGet("/studies")) {
            delete("/studies/" + study.asText());
        }
        define("CT-HEAD", "CT", "NONE");
    }

    @Test
    @DisplayName("Booking writes the scanner's worklist; images are attached only to the right patient")
    void worklistAndImages() throws Exception {
        UUID patient = PATIENTS.registered("Almaz", "Kebede", "FEMALE", "1972-03-01", bole, "BOLE-000123");
        UUID id = order(patient, "CT-HEAD", "ROUTINE");
        JsonNode booked = data(post(EXAMS + id + "/schedule", radiographer,
                Map.of("scheduledAt", NOW.plus(Duration.ofHours(1)).toString(), "room", "CT 1", "stationAet", "CT1")));
        assertThat(booked.get("worklistStatus").asText()).isEqualTo("SENT");
        assertThat(booked.get("pacsPatientId").asText()).isEqualTo("BOLE-000123");
        String accession = booked.get("accessionNumber").asText();

        JsonNode entry = worklistFor(accession);
        assertThat(entry.at("/Tags/PatientID").asText()).isEqualTo("BOLE-000123");
        assertThat(entry.at("/Tags/PatientName").asText()).isEqualTo("Kebede^Almaz^");
        assertThat(entry.at("/Tags/PatientBirthDate").asText()).isEqualTo("19720301");
        assertThat(entry.at("/Tags/PatientSex").asText()).isEqualTo("F");
        assertThat(entry.at("/Tags/ScheduledProcedureStepSequence/0/Modality").asText()).isEqualTo("CT");
        assertThat(entry.at("/Tags/ScheduledProcedureStepSequence/0/ScheduledStationAETitle").asText()).isEqualTo("CT1");
        // 05:10 UTC plus an hour, in Addis Ababa.
        assertThat(entry.at("/Tags/ScheduledProcedureStepSequence/0/ScheduledProcedureStepStartTime").asText())
                .isEqualTo("091000");

        // Moving the booking replaces the entry; there is never more than one.
        data(post(EXAMS + id + "/schedule", radiographer,
                Map.of("scheduledAt", NOW.plus(Duration.ofHours(2)).toString(), "room", "CT 1", "stationAet", "CT1")));
        assertThat(worklistCount(accession)).isEqualTo(1);
        assertThat(worklistFor(accession).at("/Tags/ScheduledProcedureStepSequence/0/ScheduledProcedureStepStartTime")
                .asText()).isEqualTo("101000");

        data(post(EXAMS + id + "/arrive", radiographer, Map.of("identityConfirmed", true)));
        assertThat(code(post(EXAMS + id + "/images/check", radiographer, null))).isEqualTo("NOT_SCANNED");
        data(post(EXAMS + id + "/start", radiographer, null));

        // Nothing in the PACS yet.
        JsonNode none = data(post(EXAMS + id + "/images/check", radiographer, null));
        assertThat(none.get("studyInstanceUid").isNull()).isTrue();
        assertThat(none.get("imageIssue").isNull()).isTrue();
        assertThat(none.get("imagesCheckedAt").isNull()).isFalse();

        // Images under another patient's ID: not attached, and said loudly.
        String wrong = image("OTHER-999", accession, null);
        JsonNode mismatch = data(post(EXAMS + id + "/images/check", radiographer, null));
        assertThat(mismatch.get("studyInstanceUid").isNull()).isTrue();
        assertThat(mismatch.get("imageIssue").asText()).contains("OTHER-999", "BOLE-000123", "not attached");
        data(post(EXAMS + id + "/images/check", radiographer, null)); // a second look does not repeat the alarm
        assertThat(jdbc.queryForObject("SELECT count(*) FROM outbox_event WHERE aggregate_id = ? "
                + "AND event_type = 'ImagingPatientMismatch'", Integer.class, id)).isEqualTo(1);

        // The PACS administrator corrects it: the right images, under the right patient.
        delete("/studies/" + wrong);
        String study = "1.2.826.0.1.3680043.10.543." + Math.abs(UUID.randomUUID().getMostSignificantBits());
        image("BOLE-000123", accession, study);
        image("BOLE-000123", accession, study);
        JsonNode linked = data(post(EXAMS + id + "/complete", radiographer, null));
        assertThat(linked.get("status").asText()).isEqualTo("COMPLETED");
        assertThat(linked.get("studyInstanceUid").asText()).isEqualTo(study);
        assertThat(linked.get("imageCount").asInt()).isEqualTo(2);
        assertThat(linked.get("imageIssue").isNull()).isTrue();
        assertThat(linked.get("pacsConnected").asBoolean()).isTrue();
        assertThat(linked.get("viewerUrl").asText())
                .isEqualTo("http://viewer.test/ohif/viewer?StudyInstanceUIDs=" + linked.get("studyInstanceUid").asText());

        data(put(EXAMS + id + "/report", radiologist, draft(null, "No acute abnormality.", null)));
        assertThat(data(post(EXAMS + id + "/report/sign", radiologist, Map.of("version", 0))).get("status").asText())
                .isEqualTo("REPORTED");
    }

    @Test
    @DisplayName("No signing without images; cancelling takes the exam off the worklist; no MRN, no booking")
    void guards() throws Exception {
        UUID patient = PATIENTS.registered("Dawit", "Girma", "MALE", "1980-07-15", bole, "BOLE-000200");
        UUID id = order(patient, "CT-HEAD", "ROUTINE");
        String accession = data(post(EXAMS + id + "/schedule", radiographer,
                Map.of("scheduledAt", NOW.toString(), "room", "CT 1"))).get("accessionNumber").asText();
        data(post(EXAMS + id + "/arrive", radiographer, Map.of("identityConfirmed", true)));
        data(post(EXAMS + id + "/start", radiographer, null));
        data(post(EXAMS + id + "/complete", radiographer, null));
        data(put(EXAMS + id + "/report", radiologist, draft(null, "Unremarkable.", null)));
        assertThat(code(post(EXAMS + id + "/report/sign", radiologist, Map.of("version", 0)))).isEqualTo("NO_IMAGES");
        assertThat(worklistCount(accession)).isEqualTo(1); // nothing arrived, so Orthanc keeps it

        UUID cancelled = order(patient, "CT-HEAD", "ROUTINE");
        String acc2 = data(post(EXAMS + cancelled + "/schedule", radiographer,
                Map.of("scheduledAt", NOW.toString(), "room", "CT 1"))).get("accessionNumber").asText();
        assertThat(worklistCount(acc2)).isEqualTo(1);
        JsonNode off = data(post(EXAMS + cancelled + "/cancel", radiographer,
                Map.of("reason", "Patient declined the scan")));
        assertThat(off.get("worklistStatus").asText()).isEqualTo("REMOVED");
        assertThat(worklistCount(acc2)).isZero();

        UUID unnumbered = order(PATIENTS.registered("Sara", "Bekele", "FEMALE", "1990-01-01", bole, null),
                "CT-HEAD", "ROUTINE");
        assertThat(code(post(EXAMS + unnumbered + "/schedule", radiographer,
                Map.of("scheduledAt", NOW.toString(), "room", "CT 1")))).isEqualTo("PATIENT_HAS_NO_MRN");
        UUID elsewhere = order(PATIENTS.registered("Sara", "Bekele", "FEMALE", "1990-01-01", piassa, "PIASSA-1"),
                "CT-HEAD", "ROUTINE");
        assertThat(code(post(EXAMS + elsewhere + "/schedule", radiographer,
                Map.of("scheduledAt", NOW.toString(), "room", "CT 1")))).isEqualTo("PATIENT_HAS_NO_MRN");
        assertThat(code(post(EXAMS + id + "/schedule", radiographer,
                Map.of("scheduledAt", NOW.toString(), "room", "CT 1", "stationAet", "ct 1"))))
                .isEqualTo("VALIDATION_FAILED");
    }

    // ---------------------------------------------------------------------------------------------

    JsonNode worklistFor(String accession) throws Exception {
        for (JsonNode w : orthancGet("/worklists")) {
            if (accession.equals(w.at("/Tags/AccessionNumber").asText())) {
                return w;
            }
        }
        throw new AssertionError("No worklist entry for " + accession);
    }

    int worklistCount(String accession) throws Exception {
        int n = 0;
        for (JsonNode w : orthancGet("/worklists")) {
            if (accession.equals(w.at("/Tags/AccessionNumber").asText())) {
                n++;
            }
        }
        return n;
    }

    /** One image, as a scanner would send it, in the given study or a new one; returns Orthanc's id for its study. */
    String image(String patientId, String accession, String studyInstanceUid) throws Exception {
        Map<String, Object> tags = new java.util.HashMap<>(Map.of("PatientID", patientId, "PatientName", "TEST^IMAGE",
                "AccessionNumber", accession, "Modality", "CT", "StudyDescription", "test image"));
        if (studyInstanceUid != null) {
            tags.put("StudyInstanceUID", studyInstanceUid);
        }
        String body = json.writeValueAsString(Map.of("Tags", tags, "Force", true));
        JsonNode r = json.readTree(send(HttpRequest.newBuilder(URI.create(base() + "/tools/create-dicom"))
                .POST(HttpRequest.BodyPublishers.ofString(body)).build()));
        return r.get("ParentStudy").asText();
    }

    JsonNode orthancGet(String path) throws Exception {
        return json.readTree(send(HttpRequest.newBuilder(URI.create(base() + path)).GET().build()));
    }

    void delete(String path) throws Exception {
        send(HttpRequest.newBuilder(URI.create(base() + path)).DELETE().build());
    }

    String send(HttpRequest request) throws Exception {
        HttpResponse<String> r = client.send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(r.statusCode()).as(r.body()).isBetween(200, 299);
        return r.body();
    }
}
