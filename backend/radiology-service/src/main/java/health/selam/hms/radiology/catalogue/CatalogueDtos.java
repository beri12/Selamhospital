package health.selam.hms.radiology.catalogue;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.UUID;

public final class CatalogueDtos {

    private CatalogueDtos() {
    }

    /**
     * An examination offered. version: when changing, the version the change
     * was made from; a change from an older version is refused.
     */
    public record ProcedureRequest(
            @NotBlank @Size(max = 60) @Pattern(regexp = "[A-Z0-9][A-Z0-9._-]*",
                    message = "uses capital letters, digits, dots, dashes and underscores") String code,
            @NotBlank @Size(max = 255) String name,
            @NotBlank String modality,
            @Size(max = 80) String bodyPart,
            @NotBlank @Pattern(regexp = "NONE|OPTIONAL|REQUIRED") String contrast,
            @NotNull @Min(1) @Max(600) Integer durationMinutes,
            @Size(max = 1000) String preparation,
            boolean active,
            Long version) {}

    public record ProcedureView(UUID id, String code, String name, String modality, String bodyPart, String contrast,
                                int durationMinutes, String preparation, boolean active, long version,
                                Instant updatedAt) {}
}
