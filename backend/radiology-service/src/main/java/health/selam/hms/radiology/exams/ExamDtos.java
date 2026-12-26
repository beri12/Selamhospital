package health.selam.hms.radiology.exams;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class ExamDtos {

    private ExamDtos() {
    }

    /** What the clinical service's OrderPlaced brings for an imaging order. */
    public record IncomingOrder(UUID clinicalOrderId, UUID encounterId, UUID organizationId, UUID facilityId,
                                UUID patientId, String procedureCode, String priority, UUID orderedBy,
                                String orderedByName, Instant orderedAt, String clinicalQuestion) {}

    /** stationAet: the AE title of the scanner that will do it, so it finds the exam in its worklist. Optional. */
    public record ScheduleRequest(@NotNull Instant scheduledAt, @NotBlank @Size(max = 60) String room,
                                  @Pattern(regexp = "[A-Z0-9_-]{1,16}",
                                          message = "is a DICOM AE title: up to 16 capital letters, digits, - or _")
                                  String stationAet) {}

    /** The radiographer confirms who the patient is, against the record, before the scan. */
    public record ArriveRequest(@AssertTrue(message = "confirm the patient's identity against the record")
                                boolean identityConfirmed) {}

    public record ContrastRequest(
            @NotBlank @Size(max = 120) String agent,
            @NotNull @DecimalMin(value = "0.01") @DecimalMax(value = "99999999.99") BigDecimal dose,
            @NotBlank @Size(max = 20) String unit,
            @NotBlank @Size(max = 30) String route,
            @NotBlank @Pattern(regexp = "NONE|MILD|MODERATE|SEVERE") String reaction,
            @Size(max = 1000) String reactionNotes,
            Instant givenAt) {}

    public record ReasonRequest(@NotBlank @Size(min = 10, max = 500) String reason) {}

    /** version: the draft's version this was written from; empty for the first draft. */
    public record DraftRequest(@Size(max = 20000) String findings, @NotBlank @Size(max = 5000) String impression,
                               Long version) {}

    /** version: the draft's version the radiologist read before signing. */
    public record SignRequest(@NotNull Long version) {}

    public record AddendumRequest(@NotBlank @Size(max = 5000) String text) {}

    public record ContrastView(UUID id, String agent, BigDecimal dose, String unit, String route, String reaction,
                               String reactionNotes, Instant givenAt, String recordedByName) {}

    public record ReportView(UUID id, String kind, String findings, String impression, String status,
                             String authorName, Instant updatedAt, Instant signedAt, long version) {}

    public record ExamView(UUID id, UUID clinicalOrderId, UUID encounterId, UUID patientId, String procedureCode,
                           String procedureName, String modality, String contrastPolicy, String priority,
                           String status, String refusedReason, Instant orderedAt, String orderedByName,
                           String clinicalQuestion, String accessionNumber, Instant scheduledAt, String room, String scheduledByName,
                           Instant arrivedAt, String arrivedByName, Instant startedAt, String startedByName,
                           Instant completedAt, String completedByName, String studyInstanceUid,
                           Integer seriesCount, Integer imageCount, Instant cancelledAt, String cancelledReason,
                           boolean awaitingReview, String reviewedByName, Instant reviewedAt,
                           String pacsPatientId, String stationAet, String worklistStatus, String worklistError,
                           String imageIssue, Instant imagesCheckedAt, String viewerUrl, boolean pacsConnected,
                           List<ContrastView> contrast, List<ReportView> reports) {}

    public record WorklistRow(UUID id, UUID patientId, String procedureCode, String procedureName, String modality,
                              String priority, String status, Instant orderedAt, String orderedByName,
                              String accessionNumber, Instant scheduledAt, String room, boolean draftStarted) {}
}
