package health.selam.hms.radiology.catalogue;

import health.selam.hms.common.api.ApiResponse;
import health.selam.hms.radiology.catalogue.CatalogueDtos.ProcedureRequest;
import health.selam.hms.radiology.catalogue.CatalogueDtos.ProcedureView;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/radiology/procedures")
@Tag(name = "Radiology catalogue", description = "The imaging examinations the organisation offers")
public class CatalogueController {

    private static final String READ = "hasAnyAuthority('PERM_order.place', 'PERM_imaging.perform', "
            + "'PERM_imaging.report', 'PERM_imaging.catalogue.manage')";
    private static final String MANAGE = "hasAuthority('PERM_imaging.catalogue.manage')";

    private final CatalogueService service;

    public CatalogueController(CatalogueService service) {
        this.service = service;
    }

    @GetMapping
    @PreAuthorize(READ)
    public ApiResponse<List<ProcedureView>> list(@RequestParam(defaultValue = "false") boolean activeOnly) {
        return ApiResponse.ok(service.list(activeOnly));
    }

    @GetMapping("/{id}")
    @PreAuthorize(READ)
    public ApiResponse<ProcedureView> get(@PathVariable UUID id) {
        return ApiResponse.ok(service.get(id));
    }

    @PostMapping
    @PreAuthorize(MANAGE)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<ProcedureView> create(@Valid @RequestBody ProcedureRequest request) {
        return ApiResponse.ok(service.create(request), "Examination added");
    }

    @PutMapping("/{id}")
    @PreAuthorize(MANAGE)
    public ApiResponse<ProcedureView> update(@PathVariable UUID id, @Valid @RequestBody ProcedureRequest request) {
        return ApiResponse.ok(service.update(id, request), "Examination changed");
    }
}
