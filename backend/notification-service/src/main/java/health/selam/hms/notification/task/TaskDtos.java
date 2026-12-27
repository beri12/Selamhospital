package health.selam.hms.notification.task;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

public final class TaskDtos {

    /** For one person or for a role, never both. dueAt is the branch's local time. */
    public record CreateRequest(@NotBlank @Size(max = 160) String title, @Size(max = 2000) String details,
                                @NotNull @Pattern(regexp = "ROUTINE|URGENT") String priority, LocalDateTime dueAt,
                                UUID assigneeId, @Size(max = 40) String assigneeRole, UUID patientId) {}

    public record AssignRequest(UUID assigneeId, @Size(max = 40) String assigneeRole, @Size(max = 500) String note) {}

    public record CompleteRequest(@Size(max = 500) String note) {}

    public record CancelRequest(@NotBlank @Size(max = 500) String reason) {}

    public record TaskView(UUID id, String title, String details, String priority, Instant dueAt, UUID patientId,
                           UUID assigneeId, String assigneeName, String assigneeRole, String status,
                           UUID createdBy, String createdByName, Instant createdAt,
                           String closedByName, Instant closedAt, String closeNote) {}

    public record TaskEvent(String action, String byName, String givenTo, String note, Instant at) {}

    public record TaskDetail(TaskView task, List<TaskEvent> history) {}

    private TaskDtos() {}
}
