package health.selam.hms.patient.event;

import java.time.Instant;
import java.util.UUID;

/**
 * Event payloads. They carry identifiers and the little that a consumer needs.
 * A clinical record is never put on the bus.
 */
public final class PatientEvents {

    public static final String AGGREGATE = "patient";

    public record PatientRegistered(
            UUID eventId, String eventType, int eventVersion,
            UUID organizationId, UUID facilityId, UUID aggregateId,
            String medicalRecordNumber, String masterIdentifier, Instant occurredAt) {

        public static PatientRegistered of(UUID organizationId, UUID facilityId, UUID patientId,
                                           String mrn, String master) {
            return new PatientRegistered(UUID.randomUUID(), "PatientRegistered", 1,
                    organizationId, facilityId, patientId, mrn, master, Instant.now());
        }
    }

    public record PatientUpdated(
            UUID eventId, String eventType, int eventVersion,
            UUID organizationId, UUID facilityId, UUID aggregateId, Instant occurredAt) {

        public static PatientUpdated of(UUID organizationId, UUID facilityId, UUID patientId) {
            return new PatientUpdated(UUID.randomUUID(), "PatientUpdated", 1,
                    organizationId, facilityId, patientId, Instant.now());
        }
    }

    public record PatientMerged(
            UUID eventId, String eventType, int eventVersion,
            UUID organizationId, UUID facilityId, UUID aggregateId,
            UUID mergedIntoId, String reason, Instant occurredAt) {

        public static PatientMerged of(UUID organizationId, UUID facilityId, UUID losingId,
                                       UUID survivingId, String reason) {
            return new PatientMerged(UUID.randomUUID(), "PatientMerged", 1,
                    organizationId, facilityId, losingId, survivingId, reason, Instant.now());
        }
    }

    private PatientEvents() {}
}
