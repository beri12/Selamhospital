package health.selam.hms.radiology.exams;

import health.selam.hms.common.api.ApiResponse;
import health.selam.hms.radiology.exams.ExamDtos.AddendumRequest;
import health.selam.hms.radiology.exams.ExamDtos.ArriveRequest;
import health.selam.hms.radiology.exams.ExamDtos.ContrastRequest;
import health.selam.hms.radiology.exams.ExamDtos.DraftRequest;
import health.selam.hms.radiology.exams.ExamDtos.ExamView;
import health.selam.hms.radiology.exams.ExamDtos.ReasonRequest;
import health.selam.hms.radiology.exams.ExamDtos.ScheduleRequest;
import health.selam.hms.radiology.exams.ExamDtos.SignRequest;
import health.selam.hms.radiology.exams.ExamDtos.WorklistRow;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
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
@RequestMapping("/api/v1/radiology")
@Tag(name = "Radiology", description = "Imaging exams: booking, the scan, contrast, the report and its review")
public class ExamController {

    private static final String STAFF = "hasAnyAuthority('PERM_imaging.perform', 'PERM_imaging.report')";
    private static final String READ = "hasAnyAuthority('PERM_imaging.perform', 'PERM_imaging.report', "
            + "'PERM_order.place', 'PERM_encounter.document')";
    private static final String PERFORM = "hasAuthority('PERM_imaging.perform')";
    private static final String REPORT = "hasAuthority('PERM_imaging.report')";

    private final ExamService service;

    public ExamController(ExamService service) {
        this.service = service;
    }

    /** Exams at one step: requested, scheduled, in-progress, to-report, or reported (the last two days). */
    @GetMapping("/worklist")
    @PreAuthorize(STAFF)
    public ApiResponse<List<WorklistRow>> worklist(@RequestParam String stage) {
        return ApiResponse.ok(service.worklist(stage));
    }

    @GetMapping("/exams")
    @PreAuthorize(READ)
    public ApiResponse<List<ExamView>> list(@RequestParam(required = false) UUID encounterId,
                                            @RequestParam(required = false) UUID patientId) {
        return ApiResponse.ok(service.list(encounterId, patientId));
    }

    @GetMapping("/exams/{id}")
    @PreAuthorize(READ)
    public ApiResponse<ExamView> get(@PathVariable UUID id) {
        return ApiResponse.ok(service.get(id));
    }

    @PostMapping("/exams/{id}/schedule")
    @PreAuthorize(PERFORM)
    public ApiResponse<ExamView> schedule(@PathVariable UUID id, @Valid @RequestBody ScheduleRequest request) {
        return ApiResponse.ok(service.schedule(id, request), "Exam booked");
    }

    @PostMapping("/exams/{id}/worklist")
    @PreAuthorize(PERFORM)
    public ApiResponse<ExamView> resendWorklist(@PathVariable UUID id) {
        return ApiResponse.ok(service.resendWorklist(id), "Worklist entry sent");
    }

    @PostMapping("/exams/{id}/images/check")
    @PreAuthorize(STAFF)
    public ApiResponse<ExamView> checkImages(@PathVariable UUID id) {
        return ApiResponse.ok(service.checkImages(id), "PACS searched");
    }

    @PostMapping("/exams/{id}/arrive")
    @PreAuthorize(PERFORM)
    public ApiResponse<ExamView> arrive(@PathVariable UUID id, @Valid @RequestBody ArriveRequest request) {
        return ApiResponse.ok(service.arrive(id), "Patient arrived");
    }

    @PostMapping("/exams/{id}/start")
    @PreAuthorize(PERFORM)
    public ApiResponse<ExamView> start(@PathVariable UUID id) {
        return ApiResponse.ok(service.start(id), "Scan started");
    }

    @PostMapping("/exams/{id}/contrast")
    @PreAuthorize(PERFORM)
    public ApiResponse<ExamView> contrast(@PathVariable UUID id, @Valid @RequestBody ContrastRequest request) {
        return ApiResponse.ok(service.recordContrast(id, request), "Contrast recorded");
    }

    @PostMapping("/exams/{id}/complete")
    @PreAuthorize(PERFORM)
    public ApiResponse<ExamView> complete(@PathVariable UUID id) {
        return ApiResponse.ok(service.complete(id), "Scan completed");
    }

    @PostMapping("/exams/{id}/cancel")
    @PreAuthorize("hasAnyAuthority('PERM_imaging.perform', 'PERM_order.place')")
    public ApiResponse<ExamView> cancel(@PathVariable UUID id, @Valid @RequestBody ReasonRequest request) {
        return ApiResponse.ok(service.cancel(id, request.reason()), "Exam cancelled");
    }

    @PutMapping("/exams/{id}/report")
    @PreAuthorize(REPORT)
    public ApiResponse<ExamView> draft(@PathVariable UUID id, @Valid @RequestBody DraftRequest request) {
        return ApiResponse.ok(service.draft(id, request), "Draft saved");
    }

    @PostMapping("/exams/{id}/report/sign")
    @PreAuthorize(REPORT)
    public ApiResponse<ExamView> sign(@PathVariable UUID id, @Valid @RequestBody SignRequest request) {
        return ApiResponse.ok(service.sign(id, request.version()), "Report signed");
    }

    @PostMapping("/exams/{id}/addenda")
    @PreAuthorize(REPORT)
    public ApiResponse<ExamView> addendum(@PathVariable UUID id, @Valid @RequestBody AddendumRequest request) {
        return ApiResponse.ok(service.addendum(id, request), "Addendum signed");
    }

    @PostMapping("/exams/{id}/review")
    @PreAuthorize("hasAuthority('PERM_order.place')")
    public ApiResponse<ExamView> review(@PathVariable UUID id) {
        return ApiResponse.ok(service.review(id), "Review recorded");
    }
}
