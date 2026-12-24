package health.selam.hms.patient.api;

import health.selam.hms.common.api.ApiResponse;
import health.selam.hms.common.api.PageResponse;
import health.selam.hms.patient.dto.DuplicateCandidate;
import health.selam.hms.patient.dto.MergeRequest;
import health.selam.hms.patient.dto.PatientResponse;
import health.selam.hms.patient.dto.PatientSummary;
import health.selam.hms.patient.dto.RegisterPatientRequest;
import health.selam.hms.patient.dto.UpdatePatientRequest;
import health.selam.hms.patient.dto.CardDtos;
import health.selam.hms.patient.service.PatientCardService;
import health.selam.hms.patient.service.PatientService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/patients")
@Tag(name = "Patients", description = "Registration, search, identifiers and merges")
public class PatientController {

    private final PatientService service;
    private final PatientCardService cards;

    public PatientController(PatientService service, PatientCardService cards) {
        this.service = service;
        this.cards = cards;
    }

    @PostMapping
    @PreAuthorize("hasAnyRole('RECEPTIONIST', 'NURSE', 'DOCTOR', 'HOSPITAL_ADMIN')")
    @Operation(summary = "Register a patient and issue a medical record number")
    public ResponseEntity<ApiResponse<PatientResponse>> register(
            @Valid @RequestBody RegisterPatientRequest request,
            @RequestParam(defaultValue = "false") boolean acceptPossibleDuplicate) {
        PatientResponse created = service.register(request, acceptPossibleDuplicate);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok(created, "Patient registered"));
    }

    @PostMapping("/duplicate-check")
    @PreAuthorize("hasAnyRole('RECEPTIONIST', 'HOSPITAL_ADMIN')")
    @Operation(summary = "Look for possible duplicates before registering")
    public ApiResponse<List<DuplicateCandidate>> duplicateCheck(@Valid @RequestBody RegisterPatientRequest request) {
        return ApiResponse.ok(service.checkForDuplicates(request));
    }

    @GetMapping("/{patientId}")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Read one patient")
    public ApiResponse<PatientResponse> findById(@PathVariable UUID patientId) {
        return ApiResponse.ok(service.findById(patientId));
    }

    @PostMapping("/summaries")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Name, sex, age and MRN of up to 200 patients, for lists such as a day's appointments")
    public ApiResponse<List<PatientSummary>> summaries(@Valid @RequestBody SummariesRequest request) {
        return ApiResponse.ok(service.summaries(request.ids()));
    }

    public record SummariesRequest(@jakarta.validation.constraints.NotNull
                                   @jakarta.validation.constraints.Size(max = 200) java.util.Set<UUID> ids) {}

    @GetMapping("/search")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Search by name, phone or national identifier")
    public ApiResponse<PageResponse<PatientResponse>> search(
            @RequestParam String term,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        Page<PatientResponse> result = service.search(term,
                PageRequest.of(page, Math.min(size, 100), Sort.by("lastName", "firstName")));
        return ApiResponse.ok(PageResponse.from(result));
    }

    @GetMapping("/lookup")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Open a record from a scanned or typed card number: the master identifier, "
            + "or an MRN of the facility you are working at")
    public ApiResponse<CardDtos.LookupResponse> lookup(@RequestParam String identifier) {
        return ApiResponse.ok(cards.lookup(identifier));
    }

    @PostMapping("/{patientId}/cards")
    @PreAuthorize("hasAnyRole('RECEPTIONIST', 'MEDICAL_RECORDS', 'HOSPITAL_ADMIN')")
    @Operation(summary = "Record that a card is printed, and return what to print on it")
    public ResponseEntity<ApiResponse<CardDtos.CardView>> issueCard(@PathVariable UUID patientId,
                                                                  @Valid @RequestBody CardDtos.IssueCardRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok(cards.issue(patientId, request.reason()), "Card issued"));
    }

    @GetMapping("/{patientId}/cards")
    @PreAuthorize("hasAnyRole('RECEPTIONIST', 'MEDICAL_RECORDS', 'HOSPITAL_ADMIN')")
    @Operation(summary = "Every card printed for this patient, newest first")
    public ApiResponse<List<CardDtos.CardIssueView>> cardHistory(@PathVariable UUID patientId) {
        return ApiResponse.ok(cards.history(patientId));
    }

    @PatchMapping("/{patientId}")
    @PreAuthorize("hasAnyRole('RECEPTIONIST', 'MEDICAL_RECORDS', 'HOSPITAL_ADMIN')")
    @Operation(summary = "Update demographic details")
    public ApiResponse<PatientResponse> update(@PathVariable UUID patientId,
                                               @Valid @RequestBody UpdatePatientRequest request) {
        return ApiResponse.ok(service.update(patientId, request), "Patient updated");
    }

    @PostMapping("/merge")
    @PreAuthorize("hasAnyRole('MEDICAL_RECORDS', 'HOSPITAL_ADMIN')")
    @Operation(summary = "Merge a duplicate into a surviving record")
    public ApiResponse<PatientResponse> merge(@Valid @RequestBody MergeRequest request) {
        return ApiResponse.ok(service.merge(request), "Records merged");
    }
}
