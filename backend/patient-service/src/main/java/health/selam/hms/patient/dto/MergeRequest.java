package health.selam.hms.patient.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.UUID;

public record MergeRequest(
        @NotNull UUID survivingPatientId,
        @NotNull UUID duplicatePatientId,
        @Size(min = 10, max = 500, message = "Give a reason of at least 10 characters")
        String reason) {}
