package health.selam.hms.clinical.consultation;

import health.selam.hms.clinical.domain.EncounterStatus;
import health.selam.hms.clinical.domain.EncounterType;
import health.selam.hms.clinical.domain.NoteType;
import health.selam.hms.clinical.triage.TriageDtos.TriageView;
import health.selam.hms.clinical.triage.TriageDtos.VitalView;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Request and response shapes for the consultation API. */
public final class ConsultationDtos {

    /**
     * Opening a consultation. With a queue ticket, opening it again returns the
     * consultation already open for that ticket instead of starting a second one.
     */
    public record StartRequest(
            @NotNull UUID patientId,
            UUID ticketId,
            UUID appointmentId,
            EncounterType encounterType) {}

    /**
     * Saving one section of the note. {@code replaces} is the version the
     * writer was looking at, or null for a section not yet written. If someone
     * saved the section in between, the save is refused rather than lost.
     */
    public record SaveNoteRequest(
            @NotNull NoteType section,
            @NotBlank @Size(max = 20000) String content,
            UUID replaces) {}

    public record AddendumRequest(@NotBlank @Size(max = 20000) String content) {}

    public record DiagnosisRequest(
            @NotNull @Pattern(regexp = "ICD-11|ICD-10") String codingSystem,
            @NotBlank @Size(max = 20) String code,
            @NotBlank @Size(max = 255) String name,
            @NotNull @Pattern(regexp = "PRIMARY|SECONDARY") String rank) {}

    public record SignRequest(@NotNull Boolean confirmed) {}

    public record CancelRequest(@NotBlank @Size(max = 500) String reason) {}

    public record NoteView(UUID id, NoteType section, String content, int version, UUID supersedesId,
                           UUID authorId, String authorName, Instant writtenAt) {}

    public record DiagnosisView(UUID id, String codingSystem, String code, String name, String rank,
                                UUID recordedBy, String recordedByName, Instant recordedAt, Instant withdrawnAt) {}

    public record EncounterView(
            UUID id, UUID patientId, UUID ticketId, UUID appointmentId, EncounterType encounterType,
            EncounterStatus status, UUID clinicianId, String clinicianName, Instant startedAt,
            Instant signedAt, String signedByName, Instant cancelledAt, String cancelReason,
            TriageView triage, List<NoteView> notes, List<NoteView> addenda,
            List<DiagnosisView> diagnoses, List<VitalView> vitals) {}

    /** One line of a patient's consultation history. */
    public record EncounterSummary(UUID id, EncounterType encounterType, EncounterStatus status,
                                   String clinicianName, Instant startedAt, Instant signedAt,
                                   String primaryDiagnosis) {}

    /**
     * One line of a doctor's own list of consultations. It carries no clinical
     * content: opening the consultation checks the care relationship again.
     */
    public record RecentEncounter(UUID id, UUID patientId, EncounterType encounterType, EncounterStatus status,
                                  Instant startedAt, Instant signedAt) {}

    private ConsultationDtos() {}
}
