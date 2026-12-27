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
            @Valid @Size(max = 20) List<RangeRequest> ranges,
            @Size(max = 10) String loincCode) {

        public AnalyteRequest(String code, String name, String resultType, String unit, Integer decimals,
                              List<RangeRequest> ranges) {
            this(code, name, resultType, unit, decimals, ranges, null);
        }
    }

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
            Long version,
            @Size(max = 500) String description,
            @Size(max = 160) String container,
            @Size(max = 500) String collectionInstructions,
            @Size(max = 160) String method,
            @Size(max = 10) String loincCode,
            @Size(max = 30) List<@NotBlank @Size(max = 160) String> synonyms) {

        public TestRequest(String code, String name, String specimenType, String department,
                           Integer turnaroundMinutes, boolean active, List<AnalyteRequest> analytes, Long version) {
            this(code, name, specimenType, department, turnaroundMinutes, active, analytes, version, null, null, null,
                    null, null, List.of());
        }
    }

    public record RangeView(String sex, Integer ageFromYears, Integer ageToYears, BigDecimal low, BigDecimal high,
                            BigDecimal criticalLow, BigDecimal criticalHigh, String label) {}

    public record AnalyteView(String code, String name, String resultType, String unit, Integer decimals,
                              List<RangeView> ranges, String loincCode) {}

    public record TestView(UUID id, String code, String name, String specimenType, String department,
                           int turnaroundMinutes, boolean active, long version, List<AnalyteView> analytes,
                           String description, String container, String collectionInstructions, String method,
                           String loincCode, List<String> synonyms) {}

    public record Measure(String code, String name) {}

    /**
     * A test found by a search. {@code matched} is the other name or the measure it was found by, and
     * {@code partOf} the panel that brought it here, when its own name did not match.
     */
    public record TestHit(UUID id, String code, String name, String description, String department,
                          String specimenType, String container, String collectionInstructions,
                          int turnaroundMinutes, String matched, String partOf, boolean favourite,
                          int orderedByYou, List<Measure> measures) {}

    /** {@code approximate}: nothing matched as typed, and these are the nearest names. */
    public record SearchView(List<TestHit> tests, boolean approximate, List<String> departments) {}

    /** A test of the starter list. {@code listed}: the catalogue already has its code. */
    public record StarterTest(String code, String name, String department, String specimenType, boolean listed) {}

    public record StarterRequest(@NotEmpty @Size(max = 300) List<@NotBlank @Size(max = 60) String> codes) {}

    private CatalogueDtos() {}
}
