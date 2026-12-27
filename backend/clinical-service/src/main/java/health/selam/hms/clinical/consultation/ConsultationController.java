package health.selam.hms.clinical.consultation;

import health.selam.hms.clinical.consultation.ConsultationDtos.AddendumRequest;
import health.selam.hms.clinical.consultation.ConsultationDtos.CancelRequest;
import health.selam.hms.clinical.consultation.ConsultationDtos.DiagnosisRequest;
import health.selam.hms.clinical.consultation.ConsultationDtos.EncounterSummary;
import health.selam.hms.clinical.consultation.ConsultationDtos.EncounterView;
import health.selam.hms.clinical.consultation.ConsultationDtos.NoteView;
import health.selam.hms.clinical.consultation.ConsultationDtos.RecentEncounter;
import health.selam.hms.clinical.consultation.ConsultationDtos.SaveNoteRequest;
import health.selam.hms.clinical.consultation.ConsultationDtos.SignRequest;
import health.selam.hms.clinical.consultation.ConsultationDtos.StartRequest;
import health.selam.hms.clinical.domain.NoteType;
import health.selam.hms.clinical.triage.TriageDtos.Vitals;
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
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Consultations. Doctors (encounter.sign) open, diagnose, sign and add
 * addenda. Anyone who documents care (encounter.document) reads and writes
 * note sections and vital signs while the consultation is open.
 */
@RestController
@RequestMapping("/api/v1/encounters")
@Tag(name = "Consultation", description = "Outpatient consultations: notes, diagnoses, signing and addenda")
public class ConsultationController {

    private static final String READ = "hasAnyAuthority('PERM_encounter.document', 'PERM_encounter.sign')";
    private static final String DOCTOR = "hasAuthority('PERM_encounter.sign')";

    private final ConsultationService service;

    public ConsultationController(ConsultationService service) {
        this.service = service;
    }

    @PostMapping
    @PreAuthorize(DOCTOR)
    @Operation(summary = "Open the consultation for a patient, or the one already open for this ticket")
    public ResponseEntity<ApiResponse<EncounterView>> start(@Valid @RequestBody StartRequest request) {
        ConsultationService.Started started = service.start(request);
        return ResponseEntity.status(started.created() ? HttpStatus.CREATED : HttpStatus.OK)
                .body(ApiResponse.ok(started.encounter(), started.created() ? "Consultation started" : "Consultation open"));
    }

    @GetMapping
    @PreAuthorize(READ)
    @Operation(summary = "A patient's consultations at this facility, newest first")
    public ApiResponse<List<EncounterSummary>> ofPatient(@RequestParam UUID patientId) {
        return ApiResponse.ok(service.ofPatient(patientId));
    }

    @GetMapping("/mine")
    @PreAuthorize(DOCTOR)
    @Operation(summary = "The caller's own latest consultations at this facility: open ones first, then newest")
    public ApiResponse<List<RecentEncounter>> mine() {
        return ApiResponse.ok(service.mine());
    }

    @GetMapping("/{encounterId}")
    @PreAuthorize(READ)
    public ApiResponse<EncounterView> get(@PathVariable UUID encounterId) {
        return ApiResponse.ok(service.get(encounterId));
    }

    @GetMapping("/{encounterId}/notes")
    @PreAuthorize(READ)
    @Operation(summary = "Every saved version of one section, newest first")
    public ApiResponse<List<NoteView>> versions(@PathVariable UUID encounterId, @RequestParam NoteType section) {
        return ApiResponse.ok(service.sectionVersions(encounterId, section));
    }

    @PutMapping("/{encounterId}/notes")
    @PreAuthorize("hasAuthority('PERM_encounter.document')")
    @Operation(summary = "Save a section of the note as a new version")
    public ApiResponse<EncounterView> saveNote(@PathVariable UUID encounterId,
                                               @Valid @RequestBody SaveNoteRequest request) {
        return ApiResponse.ok(service.saveNote(encounterId, request), "Saved");
    }

    @PostMapping("/{encounterId}/vitals")
    @PreAuthorize("hasAuthority('PERM_encounter.document')")
    public ApiResponse<EncounterView> vitals(@PathVariable UUID encounterId, @Valid @RequestBody Vitals request) {
        return ApiResponse.ok(service.recordVitals(encounterId, request), "Vital signs recorded");
    }

    @PostMapping("/{encounterId}/diagnoses")
    @PreAuthorize(DOCTOR)
    public ApiResponse<EncounterView> addDiagnosis(@PathVariable UUID encounterId,
                                                   @Valid @RequestBody DiagnosisRequest request) {
        return ApiResponse.ok(service.addDiagnosis(encounterId, request), "Diagnosis recorded");
    }

    @PostMapping("/{encounterId}/diagnoses/{diagnosisId}/withdraw")
    @PreAuthorize(DOCTOR)
    @Operation(summary = "Withdraw a diagnosis recorded in error, while the consultation is open")
    public ApiResponse<EncounterView> withdraw(@PathVariable UUID encounterId, @PathVariable UUID diagnosisId) {
        return ApiResponse.ok(service.withdrawDiagnosis(encounterId, diagnosisId), "Diagnosis withdrawn");
    }

    @PostMapping("/{encounterId}/sign")
    @PreAuthorize(DOCTOR)
    public ApiResponse<EncounterView> sign(@PathVariable UUID encounterId, @Valid @RequestBody SignRequest request) {
        return ApiResponse.ok(service.sign(encounterId, request), "Consultation signed");
    }

    @PostMapping("/{encounterId}/cancel")
    @PreAuthorize(DOCTOR)
    public ApiResponse<EncounterView> cancel(@PathVariable UUID encounterId,
                                             @Valid @RequestBody CancelRequest request) {
        return ApiResponse.ok(service.cancel(encounterId, request), "Consultation cancelled");
    }

    @PostMapping("/{encounterId}/addenda")
    @PreAuthorize(DOCTOR)
    @Operation(summary = "Add an addendum to a signed consultation")
    public ResponseEntity<ApiResponse<EncounterView>> addendum(@PathVariable UUID encounterId,
                                                               @Valid @RequestBody AddendumRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok(service.addendum(encounterId, request), "Addendum added"));
    }
}
