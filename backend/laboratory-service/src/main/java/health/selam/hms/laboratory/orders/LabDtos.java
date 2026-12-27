package health.selam.hms.laboratory.orders;

import health.selam.hms.laboratory.collection.CollectionDtos.ProblemView;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Laboratory orders as the laboratory and the doctor see them. */
public final class LabDtos {

    /** An order as it arrives from the clinical service. */
    public record IncomingOrder(UUID clinicalOrderId, UUID encounterId, UUID organizationId, UUID facilityId,
                                UUID patientId, String itemCode, String priority, UUID orderedBy,
                                String orderedByName, Instant orderedAt, String clinicalIndication,
                                String instructions) {

        public IncomingOrder(UUID clinicalOrderId, UUID encounterId, UUID organizationId, UUID facilityId,
                             UUID patientId, String itemCode, String priority, UUID orderedBy, String orderedByName,
                             Instant orderedAt) {
            this(clinicalOrderId, encounterId, organizationId, facilityId, patientId, itemCode, priority, orderedBy,
                    orderedByName, orderedAt, null, null);
        }
    }

    /** How a specimen looked when the laboratory received it. */
    public enum SpecimenCondition { GOOD, HAEMOLYSED, CLOTTED, LIPAEMIC, ICTERIC, LOW_VOLUME, LEAKING, OTHER }

    public record ReceiveRequest(@NotBlank @Size(max = 100) String barcode, SpecimenCondition condition,
                                 @Size(max = 255) String conditionNote) {}

    public record RejectRequest(@NotBlank @Size(max = 255) String reason) {}

    /** A value typed in, or the analyser reading being accepted, whose value the service takes from its own record. */
    public record ResultValue(
            @NotBlank @Pattern(regexp = "[A-Z0-9][A-Z0-9_-]{0,59}") String analyteCode,
            BigDecimal numericValue,
            @Size(max = 500) String textValue,
            UUID analyserReadingId) {}

    /**
     * Results for every analyte of the test. {@code replacesEntryId} names the
     * entry being corrected while one waits for verification, so two people
     * entering at once cannot overwrite each other. A change after release is
     * an amendment and needs a reason.
     */
    public record EnterResultsRequest(
            @NotEmpty @Size(max = 50) @Valid List<ResultValue> results,
            UUID replacesEntryId,
            @Size(max = 500) String amendmentReason) {}

    public record CriticalCallRequest(
            @NotBlank @Size(max = 160) String calledTo,
            @NotNull @AssertTrue(message = "the person called must read the values back") Boolean readBack) {}

    public record SampleView(UUID id, String barcode, String specimenType, String status, Instant collectedAt,
                             String collectedByName, Instant receivedAt, String receivedByName,
                             String rejectionReason, Instant rejectedAt, String identityConfirmedBy,
                             String identityConfirmedByName, String identityChecks, String condition,
                             String conditionNote) {}

    public record ResultView(UUID id, UUID entryId, String analyteCode, String analyteName, BigDecimal numericValue,
                             String textValue, String unit, BigDecimal referenceLow, BigDecimal referenceHigh,
                             String rangeLabel, String flag, String status, String enteredByName, Instant enteredAt,
                             String verifiedByName, Instant verifiedAt, Instant criticalCalledAt,
                             String criticalCalledTo, String amendmentReason, String source, String analyserName,
                             UUID analyserReadingId) {}

    public record OrderView(UUID id, UUID clinicalOrderId, UUID encounterId, UUID patientId, UUID testId,
                            String testCode, String testName, String specimenType, String priority, String status,
                            String refusedReason, Instant orderedAt, String orderingClinicianName,
                            Instant releasedAt, boolean amended, boolean awaitingReview, String reviewedByName,
                            Instant reviewedAt, boolean pendingEntry, boolean criticalPending,
                            List<SampleView> samples, List<ResultView> results, String clinicalIndication,
                            String instructions, String container, String collectionInstructions,
                            List<ProblemView> collectionProblems) {}

    public record WorklistRow(UUID id, UUID patientId, UUID encounterId, String testCode, String testName,
                              String specimenType, String priority, String status, Instant orderedAt,
                              String orderingClinicianName, String barcode, boolean amendment,
                              boolean criticalPending, Instant releasedAt, boolean analyserSent) {}

    /** A line of a doctor's own results to review. The values are read by opening the consultation. */
    public record ReviewRow(UUID id, UUID patientId, UUID encounterId, String testName, String priority,
                            Instant releasedAt, boolean critical, boolean abnormal) {}

    private LabDtos() {}
}
