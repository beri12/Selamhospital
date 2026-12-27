package health.selam.hms.laboratory.collection;

import health.selam.hms.common.api.ApiResponse;
import health.selam.hms.laboratory.collection.CollectionDtos.CollectRequest;
import health.selam.hms.laboratory.collection.CollectionDtos.CollectedRow;
import health.selam.hms.laboratory.collection.CollectionDtos.CollectionView;
import health.selam.hms.laboratory.collection.CollectionDtos.LabelRequest;
import health.selam.hms.laboratory.collection.CollectionDtos.LabelView;
import health.selam.hms.laboratory.collection.CollectionDtos.ProblemRequest;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/lab")
@Tag(name = "Specimen collection", description = "What to collect, the identity check, labels and problems")
public class CollectionController {

    private static final String COLLECT = "hasAuthority('PERM_lab.collect')";

    private final CollectionService service;

    public CollectionController(CollectionService service) {
        this.service = service;
    }

    /** Orders waiting for a specimen, and specimens on their way to the laboratory. */
    @GetMapping("/collection")
    @PreAuthorize(COLLECT)
    public ApiResponse<CollectionView> list() {
        return ApiResponse.ok(service.list());
    }

    @PostMapping("/collection")
    @PreAuthorize(COLLECT)
    public ApiResponse<List<CollectedRow>> collect(@Valid @RequestBody CollectRequest request) {
        return ApiResponse.ok(service.collect(request.patientId(), request), "Specimens collected");
    }

    @PostMapping("/collection/problems")
    @PreAuthorize(COLLECT)
    public ApiResponse<Void> problem(@Valid @RequestBody ProblemRequest request) {
        service.problem(request);
        return ApiResponse.ok(null, "Problem recorded");
    }

    @PostMapping("/labels")
    @PreAuthorize("hasAnyAuthority('PERM_lab.collect', 'PERM_lab.process')")
    public ApiResponse<List<LabelView>> labels(@Valid @RequestBody LabelRequest request) {
        return ApiResponse.ok(service.labels(request), "Labels ready to print");
    }
}
