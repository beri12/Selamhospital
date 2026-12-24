package health.selam.hms.laboratory.catalogue;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/** The laboratory's test catalogue: what can be ordered, what is measured, and the ranges. */
public final class CatalogueDtos {

    public record RangeRequest(
            @Pattern(regexp = "FEMALE|MALE") String sex,
            @Min(0) @Max(150) Integer ageFromYears,
            @Min(1) @Max(151) Integer ageToYears,
            BigDecimal low,
            BigDecimal high,
            BigDecimal criticalLow,
            BigDecimal criticalHigh) {}

    public record AnalyteRequest(
            @NotBlank @Pattern(regexp = "[A-Z0-9][A-Z0-9_-]{0,59}") String code,
            @NotBlank @Size(max = 160) String name,
            @NotNull @Pattern(regexp = "NUMERIC|TEXT") String resultType,
            @Size(max = 40) String unit,
            @Min(0) @Max(4) Integer decimals,
            @Valid @Size(max = 20) List<RangeRequest> ranges) {}

    /**
     * A test. When changing one, {@code version} is the version the change was
     * made from, so two people editing the same test cannot overwrite each other.
     */
    public record TestRequest(
            @NotBlank @Pattern(regexp = "[A-Z0-9][A-Z0-9_-]{0,59}") String code,
            @NotBlank @Size(max = 255) String name,
            @NotBlank @Size(max = 60) String specimenType,
            @NotBlank @Size(max = 60) String department,
            @NotNull @Min(1) @Max(10080) Integer turnaroundMinutes,
            boolean active,
            @NotEmpty @Size(max = 50) @Valid List<AnalyteRequest> analytes,
            Long version) {}

    public record RangeView(String sex, Integer ageFromYears, Integer ageToYears, BigDecimal low, BigDecimal high,
                            BigDecimal criticalLow, BigDecimal criticalHigh, String label) {}

    public record AnalyteView(String code, String name, String resultType, String unit, Integer decimals,
                              List<RangeView> ranges) {}

    public record TestView(UUID id, String code, String name, String specimenType, String department,
                           int turnaroundMinutes, boolean active, long version, List<AnalyteView> analytes) {}

    private CatalogueDtos() {}
}
