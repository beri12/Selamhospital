package health.selam.hms.appointment.patient;

import com.fasterxml.jackson.databind.JsonNode;
import health.selam.hms.common.error.AccessDeniedDomainException;
import health.selam.hms.common.error.ConflictException;
import health.selam.hms.common.error.DomainException;
import health.selam.hms.common.error.NotFoundException;
import java.time.Duration;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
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
 * Asks the patient service about a patient before booking or queueing them,
 * as the signed-in user: the patient service applies its own organisation and
 * branch rules, so a desk can only book a patient it could open. The answer is
 * not stored; a list of appointments asks the patient service for names itself.
 */
@Component
public class PatientDirectory {

    private final RestClient http;

    public PatientDirectory(@Value("${selam.appointment.patient-service-url:http://localhost:8082}") String baseUrl,
                            @Value("${selam.appointment.patient-timeout:3s}") Duration timeout) {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory();
        factory.setReadTimeout(timeout);
        this.http = RestClient.builder().baseUrl(baseUrl).requestFactory(factory).build();
    }

    /** Refuses a patient who does not exist for this user, has been merged, or has died. */
    public void requireBookable(UUID patientId) {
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
        String state = patient == null ? null : patient.path("data").path("status").asText(null);
        if ("MERGED".equals(state)) {
            throw new ConflictException("PATIENT_MERGED",
                    "This record was merged into another. Open the surviving record and book there.");
        }
        if ("DECEASED".equals(state)) {
            throw new ConflictException("PATIENT_DECEASED", "This patient is recorded as deceased.");
        }
        if (!"ACTIVE".equals(state)) {
            throw new ConflictException("PATIENT_INACTIVE", "This patient's record is not active.");
        }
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
