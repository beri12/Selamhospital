package health.selam.hms.notification.task;

import health.selam.hms.common.api.ApiResponse;
import health.selam.hms.notification.task.TaskDtos.TaskDetail;
import health.selam.hms.notification.task.TaskDtos.TaskView;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Open to all staff; the service decides what each person may see and do. */
@RestController
@RequestMapping("/api/v1/tasks")
@Tag(name = "Tasks", description = "Work staff give each other at one branch")
public class TaskController {

    private final TaskService tasks;

    public TaskController(TaskService tasks) {
        this.tasks = tasks;
    }

    @GetMapping
    @Operation(summary = "mine: open and assigned to me. team: waiting for my role. sent: open and written by me. "
            + "finished: closed in the last 30 days")
    public ApiResponse<List<TaskView>> list(@RequestParam(defaultValue = "mine") String view) {
        return ApiResponse.ok(tasks.list(view));
    }

    @PostMapping
    public ResponseEntity<ApiResponse<TaskView>> create(@Valid @RequestBody TaskDtos.CreateRequest r) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(tasks.create(r), "Task created"));
    }

    @GetMapping("/{id}")
    @Operation(summary = "A task and everything done to it")
    public ApiResponse<TaskDetail> detail(@PathVariable UUID id) {
        return ApiResponse.ok(tasks.detail(id));
    }

    @PostMapping("/{id}/take")
    public ApiResponse<TaskView> take(@PathVariable UUID id) {
        return ApiResponse.ok(tasks.take(id), "The task is yours");
    }

    @PostMapping("/{id}/assign")
    public ApiResponse<TaskView> assign(@PathVariable UUID id, @Valid @RequestBody TaskDtos.AssignRequest r) {
        return ApiResponse.ok(tasks.assign(id, r), "Task handed over");
    }

    @PostMapping("/{id}/complete")
    public ApiResponse<TaskView> complete(@PathVariable UUID id, @Valid @RequestBody TaskDtos.CompleteRequest r) {
        return ApiResponse.ok(tasks.complete(id, r), "Task done");
    }

    @PostMapping("/{id}/cancel")
    public ApiResponse<TaskView> cancel(@PathVariable UUID id, @Valid @RequestBody TaskDtos.CancelRequest r) {
        return ApiResponse.ok(tasks.cancel(id, r), "Task cancelled");
    }
}
