package health.selam.hms.admission.adt;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class AdtDtos {

    static final String WARD_TYPES = "MEDICAL|SURGICAL|MATERNITY|PAEDIATRIC|ICU|ISOLATION|RECOVERY";

    public record WardRequest(@NotBlank @Size(min = 2, max = 120) String name,
                              @NotBlank @Pattern(regexp = WARD_TYPES) String wardType,
                              @Size(max = 20) String floor) {}

    public record BedRequest(@NotBlank @Size(max = 20) @Pattern(regexp = "[A-Za-z0-9-]+") String label,
                             @Size(max = 40) String bay) {}

    /** OCCUPIED is never set by hand: only an admission occupies a bed. */
    public record BedStatusRequest(@NotBlank @Pattern(regexp = "FREE|CLEANING|ISOLATION|OUT_OF_SERVICE") String status,
                                   @Size(max = 300) String note) {}

    public record Occupant(UUID admissionId, UUID patientId, Instant admittedAt, String attendingDoctorName,
                           String status) {}

    public record BedView(UUID id, String label, String bay, String status, String statusNote, Occupant occupant) {}

    public record WardView(UUID id, String name, String wardType, String floor, boolean active, int free,
                           List<BedView> beds) {}

    public record RequestAdmission(@NotNull UUID patientId, UUID encounterId,
                                   @NotBlank @Pattern(regexp = WARD_TYPES) String wardType,
                                   @NotBlank @Pattern(regexp = "ROUTINE|URGENT|EMERGENCY") String urgency,
                                   @NotBlank @Size(min = 5, max = 2000) String reason) {}

    public record RequestView(UUID id, UUID patientId, UUID encounterId, String wardType, String urgency, String reason,
                              String status, UUID requestedBy, String requestedByName, Instant requestedAt,
                              String cancelReason) {}

    public record CancelRequest(@NotBlank @Size(min = 5, max = 500) String reason) {}

    public record AdmitRequest(@NotNull UUID requestId, @NotNull UUID bedId,
                               @NotBlank @Pattern(regexp = "ELECTIVE|EMERGENCY|TRANSFER_IN") String admissionType) {}

    public record TransferRequest(@NotNull UUID bedId, @NotBlank @Size(min = 5, max = 400) String reason) {}

    public record SummaryRequest(@NotBlank @Size(min = 20, max = 20000) String summary) {}

    public record ClearanceRequest(@NotBlank @Pattern(regexp = "PAID|DEFERRED") String basis,
                                   @NotBlank @Size(min = 3, max = 300) String reference) {}

    public record DischargeRequest(@NotBlank @Pattern(regexp = "HOME|REFERRED|AGAINST_ADVICE|DECEASED") String destination) {}

    /** Where the patient lay, and for how long; the last has no end while they are still there. */
    public record Stay(UUID wardId, String wardName, UUID bedId, String bedLabel, Instant from, Instant to,
                       String assignedByName) {}

    public record TransferView(String fromBed, String toBed, String reason, String transferredByName, Instant at) {}

    public record AdmissionView(UUID id, UUID patientId, UUID requestId, UUID encounterId, String status,
                                String admissionType, Instant admittedAt, String admittedByName,
                                UUID attendingDoctorId, String attendingDoctorName, String reason,
                                Stay current, List<Stay> stays, List<TransferView> transfers,
                                String dischargeSummary, String summarySignedByName, Instant summarySignedAt,
                                String clearanceBasis, String clearanceReference, String clearedByName,
                                Instant clearedAt, Instant dischargedAt, String dischargedByName, String destination) {}

    private AdtDtos() {}
}
