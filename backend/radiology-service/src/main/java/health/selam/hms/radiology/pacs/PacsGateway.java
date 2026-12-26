package health.selam.hms.radiology.pacs;

import com.fasterxml.jackson.databind.JsonNode;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * The PACS, as this service talks to it.
 *
 * Images are found with QIDO-RS, the standard DICOMweb search, so any PACS
 * that serves DICOMweb can be used: the Orthanc shipped here or one the
 * hospital already has. The modality worklist is written through Orthanc's
 * worklists plugin (version 1.0 and later, stored in Orthanc's database);
 * another PACS takes its worklist from its own RIS, so there it is off.
 *
 * Nothing is configured by default: until dicomweb-url is set, there is no
 * PACS, and the service says so rather than pretending images exist.
 */
@Component
public class PacsGateway {

    /** One study found in the PACS. */
    public record Study(String studyInstanceUid, String patientId, String accessionNumber, Integer seriesCount,
                        Integer imageCount, String modalities) {}

    /** What the worklist entry carries: the patient as the scanner will record them, and the exam. */
    public record WorklistEntry(String accessionNumber, String patientId, String patientName, String birthDate,
                                String sex, String modality, String stationAet, String startDate, String startTime,
                                String procedureDescription, String procedureCode, String requestingPhysician) {}

    /** The PACS could not be reached, or answered with an error. The message says which. */
    public static class PacsUnavailable extends RuntimeException {
        public PacsUnavailable(String message, Throwable cause) {
            super(message, cause);
        }
    }

    private final String dicomWebUrl;
    private final String worklistMode;
    private final String orthancUrl;
    private final String viewerUrl;
    private final RestClient http;

    public PacsGateway(@Value("${selam.radiology.pacs.dicomweb-url:}") String dicomWebUrl,
                       @Value("${selam.radiology.pacs.worklist:none}") String worklistMode,
                       @Value("${selam.radiology.pacs.orthanc-url:}") String orthancUrl,
                       @Value("${selam.radiology.pacs.username:}") String username,
                       @Value("${selam.radiology.pacs.password:}") String password,
                       @Value("${selam.radiology.pacs.viewer-url:}") String viewerUrl,
                       @Value("${selam.radiology.pacs.timeout:5s}") Duration timeout) {
        this.dicomWebUrl = stripSlash(dicomWebUrl);
        this.worklistMode = worklistMode;
        this.orthancUrl = stripSlash(orthancUrl);
        this.viewerUrl = viewerUrl;
        if (!worklistMode.equals("none") && !worklistMode.equals("orthanc")) {
            throw new IllegalStateException("selam.radiology.pacs.worklist is none or orthanc, not " + worklistMode);
        }
        if (worklistMode.equals("orthanc") && this.orthancUrl.isEmpty()) {
            throw new IllegalStateException("The Orthanc worklist needs selam.radiology.pacs.orthanc-url");
        }
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory();
        factory.setReadTimeout(timeout);
        RestClient.Builder builder = RestClient.builder().requestFactory(factory);
        if (!username.isEmpty()) {
            String basic = Base64.getEncoder().encodeToString((username + ":" + password)
                    .getBytes(StandardCharsets.UTF_8));
            builder.defaultHeader("Authorization", "Basic " + basic);
        }
        this.http = builder.build();
    }

    public boolean configured() {
        return !dicomWebUrl.isEmpty();
    }

    public boolean writesWorklist() {
        return worklistMode.equals("orthanc");
    }

    /** The viewer's address for a study, or null when no viewer is configured. */
    public String viewerUrl(String studyInstanceUid) {
        if (viewerUrl.isEmpty() || studyInstanceUid == null) {
            return null;
        }
        return viewerUrl.replace("{studyInstanceUid}", studyInstanceUid);
    }

    /** QIDO-RS: the studies carrying this accession number. */
    public List<Study> studiesByAccession(String accessionNumber) {
        URI uri = UriComponentsBuilder.fromUriString(dicomWebUrl + "/studies")
                .queryParam("AccessionNumber", accessionNumber)
                .queryParam("includefield", "00201206")
                .queryParam("includefield", "00201208")
                .queryParam("includefield", "00080061")
                .build().encode().toUri();
        JsonNode answer;
        try {
            answer = http.get().uri(uri).accept(MediaType.valueOf("application/dicom+json"), MediaType.APPLICATION_JSON)
                    .retrieve().body(JsonNode.class);
        } catch (RestClientException e) {
            throw new PacsUnavailable("The PACS could not be searched: " + e.getMessage(), e);
        }
        List<Study> studies = new ArrayList<>();
        if (answer == null) {
            return studies; // 204: nothing matches
        }
        for (JsonNode s : answer) {
            studies.add(new Study(text(s, "0020000D"), text(s, "00100020"), text(s, "00080050"),
                    number(s, "00201206"), number(s, "00201208"), joined(s, "00080061")));
        }
        return studies;
    }

    /** Writes the worklist entry; returns the PACS's identifier for it, to remove it later. */
    public String createWorklist(WorklistEntry e) {
        Map<String, Object> step = new LinkedHashMap<>();
        step.put("Modality", e.modality());
        if (e.stationAet() != null) {
            step.put("ScheduledStationAETitle", e.stationAet());
        }
        step.put("ScheduledProcedureStepStartDate", e.startDate());
        step.put("ScheduledProcedureStepStartTime", e.startTime());
        step.put("ScheduledProcedureStepDescription", e.procedureDescription());
        step.put("ScheduledProcedureStepID", e.accessionNumber());
        Map<String, Object> tags = new LinkedHashMap<>();
        tags.put("AccessionNumber", e.accessionNumber());
        tags.put("PatientID", e.patientId());
        tags.put("PatientName", e.patientName());
        tags.put("PatientBirthDate", e.birthDate() == null ? "" : e.birthDate());
        tags.put("PatientSex", e.sex());
        tags.put("RequestedProcedureID", e.accessionNumber());
        tags.put("RequestedProcedureDescription", e.procedureDescription());
        tags.put("ReferringPhysicianName", e.requestingPhysician() == null ? "" : e.requestingPhysician());
        tags.put("ScheduledProcedureStepSequence", List.of(step));
        try {
            JsonNode created = http.post().uri(orthancUrl + "/worklists/create").contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("Tags", tags)).retrieve().body(JsonNode.class);
            String id = created == null ? null : created.path("ID").asText(null);
            if (id == null) {
                throw new PacsUnavailable("The PACS did not say which worklist entry it made.", null);
            }
            return id;
        } catch (RestClientException ex) {
            throw new PacsUnavailable("The worklist entry could not be written: " + ex.getMessage(), ex);
        }
    }

    /** Removes a worklist entry; one already gone is not an error. */
    public void deleteWorklist(String id) {
        try {
            http.delete().uri(orthancUrl + "/worklists/{id}", id).retrieve().toBodilessEntity();
        } catch (org.springframework.web.client.HttpClientErrorException.NotFound gone) {
            // Already removed, for example by Orthanc once the images arrived.
        } catch (RestClientException ex) {
            throw new PacsUnavailable("The worklist entry could not be removed: " + ex.getMessage(), ex);
        }
    }

    private static String text(JsonNode study, String tag) {
        JsonNode v = study.path(tag).path("Value");
        return v.isArray() && !v.isEmpty() ? v.get(0).asText() : null;
    }

    private static Integer number(JsonNode study, String tag) {
        JsonNode v = study.path(tag).path("Value");
        return v.isArray() && !v.isEmpty() && v.get(0).canConvertToInt() ? v.get(0).asInt() : null;
    }

    private static String joined(JsonNode study, String tag) {
        JsonNode v = study.path(tag).path("Value");
        if (!v.isArray() || v.isEmpty()) {
            return null;
        }
        List<String> all = new ArrayList<>();
        v.forEach(x -> all.add(x.asText()));
        return String.join(",", all);
    }

    private static String stripSlash(String url) {
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }
}
