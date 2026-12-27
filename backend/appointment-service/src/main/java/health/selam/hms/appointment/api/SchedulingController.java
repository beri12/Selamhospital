package health.selam.hms.appointment.api;

import health.selam.hms.appointment.api.AppointmentDtos.AppointmentView;
import health.selam.hms.appointment.api.AppointmentDtos.BookRequest;
import health.selam.hms.appointment.api.AppointmentDtos.CancelRequest;
import health.selam.hms.appointment.api.AppointmentDtos.CreateScheduleRequest;
import health.selam.hms.appointment.api.AppointmentDtos.DayView;
import health.selam.hms.appointment.api.AppointmentDtos.DepartmentView;
import health.selam.hms.appointment.api.AppointmentDtos.DoctorView;
import health.selam.hms.appointment.api.AppointmentDtos.EndScheduleRequest;
import health.selam.hms.appointment.api.AppointmentDtos.RescheduleRequest;
import health.selam.hms.appointment.api.AppointmentDtos.ScheduleView;
import health.selam.hms.appointment.booking.AppointmentService;
import health.selam.hms.appointment.schedule.ScheduleService;
import health.selam.hms.common.api.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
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

/** Clinic sessions and appointments, always at the facility in the caller's token. */
@RestController
@RequestMapping("/api/v1")
public class SchedulingController {

    private static final String SCHEDULING = "hasAnyAuthority('PERM_schedule.manage', 'PERM_appointment.manage', "
            + "'PERM_queue.manage', 'PERM_queue.call')";

    private final ScheduleService schedules;
    private final AppointmentService appointments;

    public SchedulingController(ScheduleService schedules, AppointmentService appointments) {
        this.schedules = schedules;
        this.appointments = appointments;
    }

    @GetMapping("/doctors")
    @PreAuthorize(SCHEDULING)
    @Operation(summary = "Doctors who can be booked at this facility")
    public ApiResponse<List<DoctorView>> doctors() {
        return ApiResponse.ok(schedules.doctors());
    }

    @GetMapping("/clinics")
    @PreAuthorize(SCHEDULING)
    @Operation(summary = "Open clinics of this facility")
    public ApiResponse<List<DepartmentView>> clinics() {
        return ApiResponse.ok(schedules.clinics());
    }

    @GetMapping("/schedules")
    @PreAuthorize("hasAnyAuthority('PERM_schedule.manage', 'PERM_appointment.manage')")
    @Operation(summary = "Clinic sessions at this facility still running today or later")
    public ApiResponse<List<ScheduleView>> schedules() {
        return ApiResponse.ok(schedules.current());
    }

    @PostMapping("/schedules")
    @PreAuthorize("hasAuthority('PERM_schedule.manage')")
    @Operation(summary = "Add a weekly clinic session for a doctor")
    public ResponseEntity<ApiResponse<ScheduleView>> createSchedule(@Valid @RequestBody CreateScheduleRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(schedules.create(request), "Session added"));
    }

    @PostMapping("/schedules/{scheduleId}/end")
    @PreAuthorize("hasAuthority('PERM_schedule.manage')")
    @Operation(summary = "End a session after a given day; refused while patients are booked after it")
    public ApiResponse<ScheduleView> endSchedule(@PathVariable UUID scheduleId,
                                                 @Valid @RequestBody EndScheduleRequest request) {
        return ApiResponse.ok(schedules.end(scheduleId, request.lastDay()), "Session ended");
    }

    @GetMapping("/doctors/{doctorId}/day")
    @PreAuthorize("hasAuthority('PERM_appointment.manage')")
    @Operation(summary = "A doctor's slots on a local date: free, booked or past")
    public ApiResponse<DayView> day(@PathVariable UUID doctorId,
                                    @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return ApiResponse.ok(appointments.day(doctorId, date));
    }

    @GetMapping("/appointments")
    @PreAuthorize("hasAnyAuthority('PERM_appointment.manage', 'PERM_queue.manage')")
    @Operation(summary = "Appointments at this facility on a local date (date, optionally doctorId), or a "
            + "patient's appointments from today at any facility of the organisation (patientId)")
    public ApiResponse<List<AppointmentView>> list(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestParam(required = false) UUID doctorId,
            @RequestParam(required = false) UUID patientId) {
        if (patientId != null) {
            return ApiResponse.ok(appointments.ofPatient(patientId));
        }
        if (date == null) {
            throw new health.selam.hms.common.error.ConflictException("DATE_REQUIRED",
                    "Give a date, or a patient.");
        }
        return ApiResponse.ok(appointments.list(date, doctorId));
    }

    @GetMapping("/appointments/mine")
    @PreAuthorize("hasAuthority('PERM_queue.call')")
    @Operation(summary = "The caller's own appointments at this facility on a local date")
    public ApiResponse<List<AppointmentView>> mine(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return ApiResponse.ok(appointments.mine(date));
    }

    @GetMapping("/appointments/{appointmentId}")
    @PreAuthorize("hasAnyAuthority('PERM_appointment.manage', 'PERM_queue.manage')")
    public ApiResponse<AppointmentView> get(@PathVariable UUID appointmentId) {
        return ApiResponse.ok(appointments.get(appointmentId));
    }

    @PostMapping("/appointments")
    @PreAuthorize("hasAuthority('PERM_appointment.manage')")
    @Operation(summary = "Book a slot")
    public ResponseEntity<ApiResponse<AppointmentView>> book(@Valid @RequestBody BookRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(appointments.book(request), "Booked"));
    }

    @PostMapping("/appointments/{appointmentId}/reschedule")
    @PreAuthorize("hasAuthority('PERM_appointment.manage')")
    @Operation(summary = "Move a booked appointment to another free slot")
    public ApiResponse<AppointmentView> reschedule(@PathVariable UUID appointmentId,
                                                   @Valid @RequestBody RescheduleRequest request) {
        return ApiResponse.ok(appointments.reschedule(appointmentId, request.doctorId(), request.start()), "Moved");
    }

    @PostMapping("/appointments/{appointmentId}/cancel")
    @PreAuthorize("hasAuthority('PERM_appointment.manage')")
    @Operation(summary = "Cancel a booked appointment and free its slot")
    public ApiResponse<AppointmentView> cancel(@PathVariable UUID appointmentId,
                                               @Valid @RequestBody CancelRequest request) {
        return ApiResponse.ok(appointments.cancel(appointmentId, request.reason()), "Cancelled");
    }

    @PostMapping("/appointments/{appointmentId}/no-show")
    @PreAuthorize("hasAnyAuthority('PERM_appointment.manage', 'PERM_queue.manage')")
    @Operation(summary = "Record that the patient did not come")
    public ApiResponse<AppointmentView> noShow(@PathVariable UUID appointmentId) {
        return ApiResponse.ok(appointments.noShow(appointmentId), "Recorded as not attended");
    }

    @PostMapping("/appointments/{appointmentId}/check-in")
    @PreAuthorize("hasAuthority('PERM_queue.manage')")
    @Operation(summary = "Check the patient in and issue a queue ticket")
    public ApiResponse<AppointmentView> checkIn(@PathVariable UUID appointmentId) {
        return ApiResponse.ok(appointments.checkIn(appointmentId), "Checked in");
    }
}
