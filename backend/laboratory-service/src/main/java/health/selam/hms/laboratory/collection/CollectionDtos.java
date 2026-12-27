package health.selam.hms.laboratory.collection;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Taking specimens at the bedside. */
public final class CollectionDtos {

    public enum ConfirmedBy { PATIENT, RELATIVE, STAFF }

    public enum ProblemReason { ABSENT, DECLINED, NOT_PREPARED, DIFFICULT, NO_SUPPLIES, OTHER }

    /**
     * How the collector knows who the patient is. The name is always said
     * aloud, by the patient or by someone who knows them; a card number or the
     * date of birth they give is then compared with the record. A scanned card
     * alone is never enough, because cards are swapped and borrowed.
     */
    public record Identity(
            boolean nameConfirmed,
            @NotNull ConfirmedBy confirmedBy,
            @Size(max = 160) String confirmedByName,
            @Size(max = 64) String cardNumber,
            LocalDate dateOfBirth) {}

    public record CollectRequest(
            @NotNull UUID patientId,
            @NotEmpty @Size(max = 30) List<@NotNull UUID> orderIds,
            @NotNull @Valid Identity identity) {}

    public record ProblemRequest(
            @NotEmpty @Size(max = 30) List<@NotNull UUID> orderIds,
            @NotNull ProblemReason reason,
            @Size(max = 255) String note) {}

    /** The reason is needed once any of the labels has been printed before. */
    public record LabelRequest(
            @NotEmpty @Size(max = 30) List<@NotNull UUID> sampleIds,
            @Size(max = 255) String reason) {}

    public record ProblemView(String reason, String note, String recordedByName, Instant recordedAt) {}

    /** An order waiting for its specimen, with what the collector needs to take it. */
    public record WaitingRow(UUID id, UUID patientId, String testName, String specimenType, String container,
                             String collectionInstructions, String priority, Instant orderedAt,
                             String orderingClinicianName, String clinicalIndication, String instructions,
                             String rejectionReason, Instant rejectedAt, ProblemView problem) {}

    /** A specimen taken and not yet received by the laboratory. */
    public record CollectedRow(UUID sampleId, UUID orderId, UUID patientId, String testName, String specimenType,
                               String barcode, Instant collectedAt, String collectedByName, int labelsPrinted) {}

    public record CollectionView(List<WaitingRow> waiting, List<CollectedRow> collected) {}

    /** What is printed on one tube. */
    public record LabelView(UUID sampleId, String barcode, String patientName, LocalDate dateOfBirth, String sex,
                            String mrn, String testName, String specimenType, String priority, Instant collectedAt,
                            int printNumber) {}

    private CollectionDtos() {}
}
