package health.selam.hms.laboratory.analysers;

import health.selam.hms.common.api.ApiResponse;
import health.selam.hms.laboratory.analysers.AnalyserDtos.AnalyserRequest;
import health.selam.hms.laboratory.analysers.AnalyserDtos.AnalyserView;
import health.selam.hms.laboratory.analysers.AnalyserDtos.RunView;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/lab/analysers")
@Tag(name = "Laboratory analysers", description = "The analysers registered here, and what they have sent")
public class AnalyserController {

    private static final String READ =
            "hasAnyAuthority('PERM_lab.process', 'PERM_lab.verify', 'PERM_lab.catalogue.manage')";
    private static final String MANAGE = "hasAuthority('PERM_lab.catalogue.manage')";

    private final AnalyserService service;

    public AnalyserController(AnalyserService service) {
        this.service = service;
    }

    @GetMapping
    @PreAuthorize(READ)
    public ApiResponse<List<AnalyserView>> list() {
        return ApiResponse.ok(service.list());
    }

    @PostMapping
    @PreAuthorize(MANAGE)
    public ResponseEntity<ApiResponse<AnalyserView>> create(@Valid @RequestBody AnalyserRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(service.create(request), "Analyser added"));
    }

    @PutMapping("/{id}")
    @PreAuthorize(MANAGE)
    public ApiResponse<AnalyserView> update(@PathVariable UUID id, @Valid @RequestBody AnalyserRequest request) {
        return ApiResponse.ok(service.update(id, request), "Analyser saved");
    }

    @GetMapping("/runs")
    @PreAuthorize(READ)
    public ApiResponse<List<RunView>> runs(@RequestParam(defaultValue = "false") boolean unmatchedOnly) {
        return ApiResponse.ok(service.runs(unmatchedOnly));
    }
}
