package health.selam.hms.patient.dto;

import health.selam.hms.patient.domain.Sex;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Past;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Registration payload. Ethiopian naming is given name, father name and
 * grandfather name, which maps onto first, middle and last without forcing a
 * surname that does not exist.
 */
public record RegisterPatientRequest(
        @NotBlank @Size(max = 100) String firstName,
        @Size(max = 100) String middleName,
        @NotBlank @Size(max = 100) String lastName,
        @Past LocalDate dateOfBirth,
        boolean dateOfBirthEstimated,
        Sex sex,
        @Pattern(regexp = "^\\+?[0-9 ]{7,20}$", message = "Enter a phone number with 7 to 20 digits")
        String phone,
        @Email String email,
        @Size(max = 100) String nationalIdentifier,
        @Size(max = 30) String preferredLanguage,
        UUID primaryFacilityId,
        boolean consentToShareAcrossBranches,
        boolean consentToSms) {}
