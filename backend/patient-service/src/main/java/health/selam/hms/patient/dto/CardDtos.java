package health.selam.hms.patient.dto;

import health.selam.hms.patient.domain.CardIssueReason;
import health.selam.hms.patient.domain.Sex;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

public final class CardDtos {

    private CardDtos() {}

    public record IssueCardRequest(@NotNull CardIssueReason reason) {}

    /**
     * Exactly what is printed. Both barcodes carry {@code masterIdentifier} and
     * nothing else, so a lost card gives a finder no more than is written on it.
     */
    public record CardView(UUID issueId, int issueNumber, CardIssueReason reason, UUID patientId, String fullName,
                           Sex sex, LocalDate dateOfBirth, boolean dateOfBirthEstimated, Integer ageYears,
                           String masterIdentifier, String mrn, UUID mrnFacilityId, UUID facilityId,
                           Instant issuedAt, UUID issuedBy) {}

    /** One line of a patient's card history. */
    public record CardIssueView(UUID issueId, int issueNumber, CardIssueReason reason, UUID facilityId,
                                String masterIdentifier, String mrn, UUID issuedBy, Instant issuedAt) {}

    /**
     * The record a scanned or typed card number opens. {@code id} is the record
     * to show. When the number belonged to a record later merged into another,
     * {@code mergedFromId} names the old one and {@code patient} is the survivor.
     */
    public record LookupResponse(UUID id, String matchedType, UUID mergedFromId, PatientResponse patient) {}
}
