package health.selam.hms.patient.dto;

import health.selam.hms.patient.domain.IdentifierType;
import health.selam.hms.patient.domain.Patient;
import health.selam.hms.patient.domain.PatientIdentifier;
import health.selam.hms.patient.domain.PatientStatus;
import health.selam.hms.patient.domain.Sex;
import java.time.LocalDate;
import java.time.Period;
import java.util.UUID;

/**
 * What a list of patients shows: enough to tell people apart at a desk. A
 * patient whose record belongs to a branch the user cannot read comes back
 * {@code restricted}, with the identifier and nothing else, so a list can say
 * so instead of leaving a gap.
 */
public record PatientSummary(UUID id, boolean restricted, String fullName, Sex sex, LocalDate dateOfBirth,
                             Integer ageYears, String medicalRecordNumber, PatientStatus status) {

    public static PatientSummary of(Patient p, LocalDate today) {
        String mrn = p.getIdentifiers().stream()
                .filter(i -> i.getIdentifierType() == IdentifierType.MRN)
                .map(PatientIdentifier::getIdentifierValue).findFirst().orElse(null);
        Integer age = p.getDateOfBirth() == null ? null : Period.between(p.getDateOfBirth(), today).getYears();
        return new PatientSummary(p.getId(), false, p.fullName(), p.getSex(), p.getDateOfBirth(), age, mrn,
                p.getStatus());
    }

    public static PatientSummary restricted(UUID id) {
        return new PatientSummary(id, true, null, null, null, null, null, null);
    }
}
