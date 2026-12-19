package health.selam.hms.bff.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Mobile shaped payloads.
 *
 * These are not the domain models. A phone gets the fields a screen renders and
 * nothing else, which keeps a home screen under a few kilobytes on a connection
 * that charges by the megabyte.
 */
public final class MobileDtos {

    public record HomeSummary(
            NextAppointment nextAppointment,
            int resultsReady,
            int resultsNeedingContact,
            BigDecimal outstandingBalance,
            String currency,
            List<ResultCard> recentResults,
            Instant generatedAt,
            List<String> degraded) {}

    public record NextAppointment(
            UUID appointmentId, String doctorName, String department,
            String facilityName, Instant startsAt) {}

    /**
     * A result card for a patient. The value is deliberately absent for
     * anything the patient should not read without a clinician, so a client bug
     * cannot expose it.
     */
    public record ResultCard(
            UUID id, String name, Instant reportedAt, String state,
            String value, String unit, String referenceRange) {}

    public record RoundPatient(
            UUID patientId, String fullName, String medicalRecordNumber, String bed,
            Integer ageYears, String sex, List<String> allergies,
            String summary, int newsScore, Instant observedAt) {}

    public record DueDose(
            UUID doseId, UUID patientId, String patientName, String bed,
            String drugName, String drugClass, String productCode,
            String dose, String route, Instant dueAt, boolean controlled) {}

    private MobileDtos() {}
}
