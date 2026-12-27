package health.selam.hms.laboratory.analysers;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class AnalyserDtos {

    /** unit is how the analyser writes the unit, when it differs from the catalogue's. */
    public record CodeRequest(@NotBlank @Size(max = 60) String code, @NotBlank @Size(max = 60) String testCode,
                              @NotBlank @Size(max = 60) String analyteCode, @Size(max = 40) String unit) {}

    /**
     * sender is the name the analyser gives itself, and address the IP address
     * it must call from, if that is to be checked. version is the one the
     * change was made from.
     */
    public record AnalyserRequest(
            @NotBlank @Size(max = 160) String name,
            @NotNull @Pattern(regexp = "HL7_V2|ASTM") String protocol,
            @NotBlank @Size(max = 80) String sender,
            @Pattern(regexp = "[0-9a-fA-F.:]{2,45}") String address,
            boolean active,
            @NotNull @Size(max = 300) @Valid List<CodeRequest> codes,
            Long version) {}

    public record CodeView(String code, String testCode, String testName, String analyteCode, String analyteName,
                           String unit) {}

    public record AnalyserView(UUID id, String name, String protocol, String sender, String address, boolean active,
                               long version, Instant lastMessageAt, List<CodeView> codes) {}

    public record SentReading(String code, String name, String value, String unit, String flags, String status) {}

    /** state: MATCHED, QC, TEST, SPECIMEN_UNKNOWN, SPECIMEN_AMBIGUOUS or SPECIMEN_REJECTED. */
    public record RunView(UUID id, UUID analyserId, String analyserName, Instant receivedAt, String state,
                          String specimenIds, List<SentReading> readings) {}

    /** The latest an analyser sent for one analyte: numericValue or textValue when it can be used, or a problem. */
    public record ReadingView(UUID id, String analyteCode, String analyserName, String sentValue, String sentUnit,
                              String flags, Instant receivedAt, Instant analysedAt, BigDecimal numericValue,
                              String textValue, String problem) {}

    /** unmappedCodes came for this specimen but stand for nothing the test measures. */
    public record OrderReadings(List<ReadingView> readings, List<String> unmappedCodes) {}

    private AnalyserDtos() {}
}
