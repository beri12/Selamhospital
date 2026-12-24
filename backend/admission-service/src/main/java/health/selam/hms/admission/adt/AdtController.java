package health.selam.hms.admission.adt;

import health.selam.hms.admission.adt.AdtDtos.AdmissionView;
import health.selam.hms.admission.adt.AdtDtos.RequestView;
import health.selam.hms.admission.adt.AdtDtos.WardView;
import health.selam.hms.common.api.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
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
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
@Tag(name = "Admission", description = "Wards, beds, admission, transfer and discharge")
public class AdtController {

    static final String WARDS = "hasAuthority('PERM_ward.manage')";
    static final String MANAGE = "hasAuthority('PERM_admission.manage')";
    static final String REQUEST = "hasAuthority('PERM_admission.request')";
    static final String SIGN = "hasAuthority('PERM_encounter.sign')";
    static final String BILLING = "hasAnyAuthority('PERM_billing.collect', 'PERM_billing.approve')";
    static final String READ = "hasAnyAuthority('PERM_admission.manage', 'PERM_admission.request', "
            + "'PERM_encounter.document', 'PERM_ward.manage', 'PERM_billing.collect', 'PERM_billing.approve')";

    private final AdtService adt;

    public AdtController(AdtService adt) {
        this.adt = adt;
    }

    @GetMapping("/wards")
    @PreAuthorize(READ)
    @Operation(summary = "The bed board: wards here, their beds and who is in them")
    public ApiResponse<List<WardView>> board() {
        return ApiResponse.ok(adt.board());
    }

    @PostMapping("/wards")
    @PreAuthorize(WARDS)
    public ResponseEntity<ApiResponse<WardView>> createWard(@Valid @RequestBody AdtDtos.WardRequest r) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(adt.createWard(r), "Ward created"));
    }

    @PostMapping("/wards/{wardId}/beds")
    @PreAuthorize(WARDS)
    public ResponseEntity<ApiResponse<WardView>> addBed(@PathVariable UUID wardId, @Valid @RequestBody AdtDtos.BedRequest r) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(adt.addBed(wardId, r), "Bed added"));
    }

    @PostMapping("/beds/{bedId}/status")
    @PreAuthorize(MANAGE)
    @Operation(summary = "Cleaned, out of service, isolation or free again; never while occupied")
    public ApiResponse<AdtDtos.BedView> bedStatus(@PathVariable UUID bedId, @Valid @RequestBody AdtDtos.BedStatusRequest r) {
        return ApiResponse.ok(adt.bedStatus(bedId, r));
    }

    @PostMapping("/admissions/requests")
    @PreAuthorize(REQUEST)
    public ResponseEntity<ApiResponse<RequestView>> request(@Valid @RequestBody AdtDtos.RequestAdmission r) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(adt.request(r), "Admission requested"));
    }

    @GetMapping("/admissions/requests")
    @PreAuthorize(READ)
    @Operation(summary = "Requests waiting for a bed here, emergencies first")
    public ApiResponse<List<RequestView>> waiting() {
        return ApiResponse.ok(adt.waiting());
    }

    @PostMapping("/admissions/requests/{requestId}/cancel")
    @PreAuthorize("hasAnyAuthority('PERM_admission.manage', 'PERM_admission.request')")
    public ApiResponse<RequestView> cancel(@PathVariable UUID requestId, @Valid @RequestBody AdtDtos.CancelRequest r) {
        return ApiResponse.ok(adt.cancel(requestId, r.reason()), "Request cancelled");
    }

    @PostMapping("/admissions")
    @PreAuthorize(MANAGE)
    @Operation(summary = "Admit the patient of a waiting request to a free bed")
    public ResponseEntity<ApiResponse<AdmissionView>> admit(@Valid @RequestBody AdtDtos.AdmitRequest r) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(adt.admit(r), "Patient admitted"));
    }

    @GetMapping("/admissions")
    @PreAuthorize(READ)
    public ApiResponse<List<AdmissionView>> admissions(@RequestParam(required = false) UUID patientId) {
        return ApiResponse.ok(patientId == null ? adt.current() : adt.ofPatient(patientId));
    }

    @GetMapping("/admissions/{admissionId}")
    @PreAuthorize(READ)
    public ApiResponse<AdmissionView> get(@PathVariable UUID admissionId) {
        return ApiResponse.ok(adt.get(admissionId));
    }

    @PostMapping("/admissions/{admissionId}/transfer")
    @PreAuthorize(MANAGE)
    public ApiResponse<AdmissionView> transfer(@PathVariable UUID admissionId, @Valid @RequestBody AdtDtos.TransferRequest r) {
        return ApiResponse.ok(adt.transfer(admissionId, r), "Patient moved");
    }

    @PostMapping("/admissions/{admissionId}/discharge-summary")
    @PreAuthorize(SIGN)
    @Operation(summary = "The doctor writes and signs the discharge summary; signed, it is kept as written")
    public ApiResponse<AdmissionView> summary(@PathVariable UUID admissionId, @Valid @RequestBody AdtDtos.SummaryRequest r) {
        return ApiResponse.ok(adt.signSummary(admissionId, r.summary()), "Discharge summary signed");
    }

    @PostMapping("/admissions/{admissionId}/financial-clearance")
    @PreAuthorize(BILLING)
    @Operation(summary = "Billing records the bill settled, or a supervisor deferred, before discharge")
    public ApiResponse<AdmissionView> clear(@PathVariable UUID admissionId, @Valid @RequestBody AdtDtos.ClearanceRequest r) {
        return ApiResponse.ok(adt.clear(admissionId, r), "Bill cleared for discharge");
    }

    @PostMapping("/admissions/{admissionId}/discharge")
    @PreAuthorize(MANAGE)
    public ApiResponse<AdmissionView> discharge(@PathVariable UUID admissionId, @Valid @RequestBody AdtDtos.DischargeRequest r) {
        return ApiResponse.ok(adt.discharge(admissionId, r.destination()), "Patient discharged");
    }
}
