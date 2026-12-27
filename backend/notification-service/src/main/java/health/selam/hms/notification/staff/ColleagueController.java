package health.selam.hms.notification.staff;

import health.selam.hms.common.api.ApiResponse;
import health.selam.hms.common.tenant.TenantContext;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/colleagues")
@Tag(name = "Colleagues", description = "Who can be written to or given a task")
public class ColleagueController {

    public record ColleagueView(UUID id, String fullName, List<String> roles) {}

    private final Colleagues colleagues;

    public ColleagueController(Colleagues colleagues) {
        this.colleagues = colleagues;
    }

    @GetMapping
    @Operation(summary = "The other staff of the branch being worked at: names and roles, no contact details")
    public ApiResponse<List<ColleagueView>> list() {
        TenantContext.Principal p = colleagues.me();
        return ApiResponse.ok(colleagues.here(p).stream().filter(c -> !c.userId().equals(p.userId()))
                .map(c -> new ColleagueView(c.userId(), c.fullName(), c.roles())).toList());
    }
}
