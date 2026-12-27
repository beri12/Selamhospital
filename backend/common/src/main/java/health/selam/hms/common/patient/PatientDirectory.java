package health.selam.hms.common.patient;

import com.fasterxml.jackson.databind.JsonNode;
import health.selam.hms.common.error.AccessDeniedDomainException;
import health.selam.hms.common.error.ConflictException;
import health.selam.hms.common.error.DomainException;
import health.selam.hms.common.error.NotFoundException;
import java.time.Duration;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/**
 * Asks the patient service about a patient before acting for them, as the
 * signed-in user: the patient service applies its own organisation and branch
 * rules, so a user can only act for a patient they could open. Nothing is
 * stored. A service turns this on by setting {@code selam.patients.service-url}.
 */
@Component
@ConditionalOnProperty(prefix = "selam.patients", name = "service-url")
public class PatientDirectory {

    /** What a caller may need to know about a patient it acts for. Age is null when the date of birth is not recorded. */
    public record PatientFacts(UUID id, String status, String sex, Integer ageYears) {}

    /**
     * Who the patient is, for a record that leaves this system with the
     * patient's identity on it, such as a scanner's worklist. mrn is the
     * medical record number at the given facility, or null if there is none.
     */
    public record PatientDemographics(UUID id, String status, String firstName, String middleName, String lastName,
                                      LocalDate dateOfBirth, String sex, String mrn) {}

    private final RestClient http;

    public PatientDirectory(@Value("${selam.patients.service-url}") String baseUrl,
                            @Value("${selam.patients.timeout:3s}") Duration timeout) {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory();
        factory.setReadTimeout(timeout);
        this.http = RestClient.builder().baseUrl(baseUrl).requestFactory(factory).build();
    }

    /** Refuses a patient who does not exist for this user, has been merged, has died, or is inactive. */
    public PatientFacts requireActive(UUID patientId) {
        PatientFacts facts = requireVisible(patientId);
        refuseUnlessActive(facts.status());
        return facts;
    }

    private static void refuseUnlessActive(String state) {
        if ("MERGED".equals(state)) {
            throw new ConflictException("PATIENT_MERGED",
                    "This record was merged into another. Open the surviving record and work there.");
        }
        if ("DECEASED".equals(state)) {
            throw new ConflictException("PATIENT_DECEASED", "This patient is recorded as deceased.");
        }
        if (!"ACTIVE".equals(state)) {
            throw new ConflictException("PATIENT_INACTIVE", "This patient's record is not active.");
        }
    }

    /** Refuses only a patient this user may not open; for reading history, whatever the record's state. */
    public PatientFacts requireVisible(UUID patientId) {
        JsonNode data = fetch(patientId);
        JsonNode age = data.path("ageYears");
        return new PatientFacts(patientId, data.path("status").asText(null), data.path("sex").asText(null),
                age.isNumber() ? age.asInt() : null);
    }

    /** As requireActive, with the name, date of birth and the MRN at the given facility. */
    public PatientDemographics requireActiveDemographics(UUID patientId, UUID facilityId) {
        PatientDemographics who = requireVisibleDemographics(patientId, facilityId);
        refuseUnlessActive(who.status());
        return who;
    }

    /** As requireVisible, with the name, date of birth and the MRN at the given facility. */
    public PatientDemographics requireVisibleDemographics(UUID patientId, UUID facilityId) {
        JsonNode data = fetch(patientId);
        String mrn = mrn(data, facilityId);
        String dob = data.path("dateOfBirth").asText(null);
        return new PatientDemographics(patientId, data.path("status").asText(null), data.path("firstName").asText(null),
                data.path("middleName").asText(null), data.path("lastName").asText(null),
                dob == null ? null : LocalDate.parse(dob), data.path("sex").asText(null), mrn);
    }

    /** The medical record number at the given facility of a patient this user may open, whatever the record's state. */
    public Optional<String> visibleMrn(UUID patientId, UUID facilityId) {
        return Optional.ofNullable(mrn(fetch(patientId), facilityId));
    }

    /** The patient a card or record number belongs to; for a merged record, the surviving one. */
    public UUID lookup(String identifier) {
        JsonNode found;
        try {
            found = http.get().uri("/api/v1/patients/lookup?identifier={i}", identifier)
                    .header("Authorization", "Bearer " + bearer())
                    .retrieve().body(JsonNode.class);
        } catch (RestClientResponseException e) {
            HttpStatus status = HttpStatus.resolve(e.getStatusCode().value());
            if (status == HttpStatus.NOT_FOUND || status == HttpStatus.BAD_REQUEST) {
                throw new DomainException("CARD_NOT_RECOGNISED",
                        "No patient has that card number. Scan it again, or check what was typed.",
                        HttpStatus.BAD_REQUEST);
            }
            if (status == HttpStatus.FORBIDDEN) {
                throw new AccessDeniedDomainException("This card belongs to a patient of another branch.");
            }
            throw unavailable(e);
        } catch (ResourceAccessException e) {
            throw unavailable(e);
        }
        if (found == null || !found.path("data").hasNonNull("id")) {
            throw unavailable(new IllegalStateException("Empty answer from the patient service"));
        }
        return UUID.fromString(found.path("data").path("id").asText());
    }

    private static String mrn(JsonNode data, UUID facilityId) {
        String mrn = null;
        for (JsonNode id : data.path("identifiers")) {
            if ("MRN".equals(id.path("type").asText()) && facilityId.toString().equals(id.path("facilityId").asText())) {
                mrn = id.path("value").asText(null);
            }
        }
        return mrn;
    }

    private JsonNode fetch(UUID patientId) {
        JsonNode patient;
        try {
            patient = http.get().uri("/api/v1/patients/{id}", patientId)
                    .header("Authorization", "Bearer " + bearer())
                    .retrieve().body(JsonNode.class);
        } catch (RestClientResponseException e) {
            HttpStatus status = HttpStatus.resolve(e.getStatusCode().value());
            if (status == HttpStatus.NOT_FOUND) {
                throw new NotFoundException("PATIENT_NOT_FOUND", "No patient with that identifier.");
            }
            if (status == HttpStatus.FORBIDDEN) {
                throw new AccessDeniedDomainException("This patient's record belongs to another branch.");
            }
            throw unavailable(e);
        } catch (ResourceAccessException e) {
            throw unavailable(e);
        }
        if (patient == null) {
            throw unavailable(new IllegalStateException("Empty answer from the patient service"));
        }
        return patient.path("data");
    }

    private static String bearer() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth instanceof JwtAuthenticationToken jwt) {
            return jwt.getToken().getTokenValue();
        }
        throw new IllegalStateException("No signed-in user to ask the patient service as");
    }

    private static DomainException unavailable(Exception cause) {
        DomainException e = new DomainException("PATIENT_SERVICE_UNAVAILABLE",
                "Patient records cannot be reached right now, so the patient cannot be checked. Try again shortly.",
                HttpStatus.SERVICE_UNAVAILABLE);
        e.initCause(cause);
        return e;
    }
}
