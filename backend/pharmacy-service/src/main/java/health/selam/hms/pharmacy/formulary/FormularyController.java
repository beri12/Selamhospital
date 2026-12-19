package health.selam.hms.pharmacy.formulary;

import health.selam.hms.common.api.ApiResponse;
import health.selam.hms.pharmacy.formulary.FormularyDtos.MedicineRequest;
import health.selam.hms.pharmacy.formulary.FormularyDtos.MedicineView;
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
@RequestMapping("/api/v1/pharmacy/medicines")
@Tag(name = "Formulary", description = "Medicines that can be prescribed and stocked")
public class FormularyController {

    private static final String READ = "hasAnyAuthority('PERM_formulary.manage', 'PERM_prescription.write', "
            + "'PERM_pharmacy.dispense', 'PERM_stock.manage', 'PERM_encounter.document')";
    private static final String MANAGE = "hasAuthority('PERM_formulary.manage')";

    private final FormularyService service;

    public FormularyController(FormularyService service) {
        this.service = service;
    }

    @GetMapping
    @PreAuthorize(READ)
    public ApiResponse<List<MedicineView>> list(@RequestParam(defaultValue = "false") boolean activeOnly) {
        return ApiResponse.ok(service.list(activeOnly));
    }

    @PostMapping
    @PreAuthorize(MANAGE)
    public ResponseEntity<ApiResponse<MedicineView>> create(@Valid @RequestBody MedicineRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(service.create(request), "Medicine listed"));
    }

    @PutMapping("/{id}")
    @PreAuthorize(MANAGE)
    public ApiResponse<MedicineView> update(@PathVariable UUID id, @Valid @RequestBody MedicineRequest request) {
        return ApiResponse.ok(service.update(id, request), "Medicine saved");
    }
}
