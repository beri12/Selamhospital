package health.selam.hms.patient.dto;

import health.selam.hms.patient.domain.Patient;
import health.selam.hms.patient.domain.PatientIdentifier;
import health.selam.hms.patient.domain.PatientStatus;
import health.selam.hms.patient.domain.Sex;
import java.time.Instant;
import java.time.LocalDate;
import java.time.Period;
import java.util.List;
import java.util.UUID;

public record PatientResponse(
        UUID id,
        String fullName,
        String firstName,
        String middleName,
        String lastName,
        LocalDate dateOfBirth,
        Integer ageYears,
        Sex sex,
        String phone,
        String email,
        String preferredLanguage,
        PatientStatus status,
        UUID primaryFacilityId,
        List<IdentifierView> identifiers,
        Instant createdAt) {

    public record IdentifierView(String type, String value, UUID facilityId) {}

    public static PatientResponse from(Patient p) {
        Integer age = p.getDateOfBirth() == null ? null
                : Period.between(p.getDateOfBirth(), LocalDate.now()).getYears();
        List<IdentifierView> ids = p.getIdentifiers().stream()
                .map(PatientResponse::toView)
                .toList();
        return new PatientResponse(p.getId(), p.fullName(), p.getFirstName(), p.getMiddleName(), p.getLastName(),
                p.getDateOfBirth(), age, p.getSex(), p.getPhone(), p.getEmail(), p.getPreferredLanguage(),
                p.getStatus(), p.getPrimaryFacilityId(), ids, p.getCreatedAt());
    }

    private static IdentifierView toView(PatientIdentifier i) {
        return new IdentifierView(i.getIdentifierType().name(), i.getIdentifierValue(), i.getFacilityId());
    }
}
