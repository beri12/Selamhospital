package health.selam.hms.patient.dto;

import java.util.UUID;

/** A possible match shown to the receptionist before a new record is created. */
public record DuplicateCandidate(UUID patientId, String fullName, String mrn, String detail, int scorePercent) {}
