package health.selam.hms.audit.api;

import health.selam.hms.common.api.ApiResponse;
import health.selam.hms.common.api.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.Instant;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/audit")
@Tag(name = "Audit", description = "The append only trail of sensitive reads and changes")
public class AuditController {

    private final AuditQueryService queries;

    public AuditController(AuditQueryService queries) {
        this.queries = queries;
    }

    @GetMapping("/events")
    @PreAuthorize("hasAuthority('PERM_audit.read')")
    @Operation(summary = "Search the trail, newest first. Without a range, the last 30 days.")
    public ApiResponse<PageResponse<AuditQueryService.AuditView>> events(
            @RequestParam(required = false) UUID facilityId,
            @RequestParam(required = false) UUID userId,
            @RequestParam(required = false) String resourceType,
            @RequestParam(required = false) String resourceId,
            @RequestParam(required = false) String action,
            @RequestParam(required = false) String outcome,
            @RequestParam(required = false) Boolean breakGlass,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        return ApiResponse.ok(queries.search(new AuditQueryService.AuditSearch(facilityId, userId, resourceType,
                resourceId, action, outcome, breakGlass, from, to, page, size)));
    }
}
