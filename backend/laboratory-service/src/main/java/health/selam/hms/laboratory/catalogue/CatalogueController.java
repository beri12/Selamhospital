package health.selam.hms.laboratory.catalogue;

import health.selam.hms.common.api.ApiResponse;
import health.selam.hms.laboratory.catalogue.CatalogueDtos.SearchView;
import health.selam.hms.laboratory.catalogue.CatalogueDtos.StarterRequest;
import health.selam.hms.laboratory.catalogue.CatalogueDtos.StarterTest;
import health.selam.hms.laboratory.catalogue.CatalogueDtos.TestRequest;
import health.selam.hms.laboratory.catalogue.CatalogueDtos.TestView;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/lab/tests")
@Tag(name = "Laboratory catalogue", description = "Tests, analytes and the laboratory's ranges")
public class CatalogueController {

    private static final String READ = "hasAnyAuthority('PERM_lab.catalogue.manage', 'PERM_order.place', "
            + "'PERM_lab.process', 'PERM_lab.verify', 'PERM_encounter.document')";
    private static final String MANAGE = "hasAuthority('PERM_lab.catalogue.manage')";

    private final CatalogueService service;

    private final TestSearch search;
    private final StarterCatalogue starter;

    public CatalogueController(CatalogueService service, TestSearch search, StarterCatalogue starter) {
        this.search = search;
        this.starter = starter;
        this.service = service;
    }

    @GetMapping
    @PreAuthorize(READ)
    public ApiResponse<List<TestView>> list(@RequestParam(defaultValue = "false") boolean activeOnly) {
        return ApiResponse.ok(service.list(activeOnly));
    }

    /** With no words and no department, the signed-in person's favourites and the tests they order most. */
    @GetMapping("/search")
    @PreAuthorize(READ)
    public ApiResponse<SearchView> search(@RequestParam(defaultValue = "") @Size(max = 100) String q,
                                          @RequestParam(required = false) @Size(max = 60) String department) {
        return ApiResponse.ok(search.search(q, department));
    }

    @PutMapping("/{id}/favourite")
    @PreAuthorize(READ)
    public ResponseEntity<Void> favourite(@PathVariable UUID id) {
        search.favourite(id, true);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/{id}/favourite")
    @PreAuthorize(READ)
    public ResponseEntity<Void> notFavourite(@PathVariable UUID id) {
        search.favourite(id, false);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/starter")
    @PreAuthorize(MANAGE)
    public ApiResponse<List<StarterTest>> starter() {
        return ApiResponse.ok(starter.list());
    }

    /** Adds tests from the starter list, not offered until someone has reviewed them. */
    @PostMapping("/starter")
    @PreAuthorize(MANAGE)
    public ResponseEntity<ApiResponse<List<TestView>>> addFromStarter(@Valid @RequestBody StarterRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(starter.add(request.codes())));
    }

    @GetMapping("/{id}")
    @PreAuthorize(READ)
    public ApiResponse<TestView> get(@PathVariable UUID id) {
        return ApiResponse.ok(service.get(id));
    }

    @PostMapping
    @PreAuthorize(MANAGE)
    public ResponseEntity<ApiResponse<TestView>> create(@Valid @RequestBody TestRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(service.create(request), "Test added"));
    }

    @PutMapping("/{id}")
    @PreAuthorize(MANAGE)
    public ApiResponse<TestView> update(@PathVariable UUID id, @Valid @RequestBody TestRequest request) {
        return ApiResponse.ok(service.update(id, request), "Test saved");
    }
}
