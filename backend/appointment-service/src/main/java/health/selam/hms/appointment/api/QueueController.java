package health.selam.hms.appointment.api;

import health.selam.hms.appointment.api.AppointmentDtos.BoardView;
import health.selam.hms.appointment.api.AppointmentDtos.CallRequest;
import health.selam.hms.appointment.api.AppointmentDtos.TicketView;
import health.selam.hms.appointment.api.AppointmentDtos.TriageRequest;
import health.selam.hms.appointment.api.AppointmentDtos.WalkInRequest;
import health.selam.hms.appointment.queue.QueueService;
import health.selam.hms.common.api.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** Today's queue of each clinic at the facility in the caller's token. */
@RestController
@RequestMapping("/api/v1")
public class QueueController {

    private static final String READ = "hasAnyAuthority('PERM_queue.manage', 'PERM_queue.call', 'PERM_triage.record')";

    private final QueueService queue;

    public QueueController(QueueService queue) {
        this.queue = queue;
    }

    @GetMapping("/clinics/{departmentId}/queue")
    @PreAuthorize(READ)
    @Operation(summary = "Waiting, called and in-room tickets, by triage level then arrival")
    public ApiResponse<BoardView> board(@PathVariable UUID departmentId) {
        return ApiResponse.ok(queue.board(departmentId));
    }

    @GetMapping(path = "/clinics/{departmentId}/queue/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @PreAuthorize(READ)
    @Operation(summary = "Server-sent events: 'queue' whenever the queue changes. Carries no patient detail.")
    public SseEmitter stream(@PathVariable UUID departmentId) {
        return queue.stream(departmentId);
    }

    @PostMapping("/clinics/{departmentId}/queue")
    @PreAuthorize("hasAuthority('PERM_queue.manage')")
    @Operation(summary = "Queue a walk-in patient")
    public ResponseEntity<ApiResponse<TicketView>> walkIn(@PathVariable UUID departmentId,
                                                          @Valid @RequestBody WalkInRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok(queue.walkIn(departmentId, request.patientId()), "Ticket issued"));
    }

    @PostMapping("/clinics/{departmentId}/queue/call-next")
    @PreAuthorize("hasAuthority('PERM_queue.call')")
    @Operation(summary = "Call the first waiting patient")
    public ApiResponse<TicketView> callNext(@PathVariable UUID departmentId,
                                            @Valid @RequestBody(required = false) CallRequest request) {
        return ApiResponse.ok(queue.callNext(departmentId, request == null ? null : request.room()), "Called");
    }

    @PostMapping("/tickets/{ticketId}/call")
    @PreAuthorize("hasAuthority('PERM_queue.call')")
    @Operation(summary = "Call, or call again, one patient")
    public ApiResponse<TicketView> call(@PathVariable UUID ticketId,
                                        @Valid @RequestBody(required = false) CallRequest request) {
        return ApiResponse.ok(queue.call(ticketId, request == null ? null : request.room()), "Called");
    }

    @PostMapping("/tickets/{ticketId}/start")
    @PreAuthorize("hasAuthority('PERM_queue.call')")
    @Operation(summary = "The patient is in the room")
    public ApiResponse<TicketView> start(@PathVariable UUID ticketId) {
        return ApiResponse.ok(queue.start(ticketId), "In the room");
    }

    @PostMapping("/tickets/{ticketId}/complete")
    @PreAuthorize("hasAuthority('PERM_queue.call')")
    @Operation(summary = "The visit is finished")
    public ApiResponse<TicketView> complete(@PathVariable UUID ticketId) {
        return ApiResponse.ok(queue.complete(ticketId), "Finished");
    }

    @PostMapping("/tickets/{ticketId}/abandon")
    @PreAuthorize("hasAnyAuthority('PERM_queue.call', 'PERM_queue.manage')")
    @Operation(summary = "The patient left before being seen")
    public ApiResponse<TicketView> abandon(@PathVariable UUID ticketId) {
        return ApiResponse.ok(queue.abandon(ticketId), "Marked as left");
    }

    @PostMapping("/tickets/{ticketId}/triage")
    @PreAuthorize("hasAuthority('PERM_triage.record')")
    @Operation(summary = "Change a waiting patient's triage level, which reorders the queue")
    public ApiResponse<TicketView> triage(@PathVariable UUID ticketId, @Valid @RequestBody TriageRequest request) {
        return ApiResponse.ok(queue.triage(ticketId, request.level()), "Triage level changed");
    }
}
