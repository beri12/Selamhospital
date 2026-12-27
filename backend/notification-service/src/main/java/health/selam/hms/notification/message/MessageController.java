package health.selam.hms.notification.message;

import health.selam.hms.common.api.ApiResponse;
import health.selam.hms.notification.message.MessageDtos.ConversationView;
import health.selam.hms.notification.message.MessageDtos.MessageView;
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

/** Open to all staff; the service refuses patient accounts and everyone outside the conversation. */
@RestController
@RequestMapping("/api/v1/messages/conversations")
@Tag(name = "Messages", description = "Conversations between staff")
public class MessageController {

    private final MessageService messages;

    public MessageController(MessageService messages) {
        this.messages = messages;
    }

    @GetMapping
    @Operation(summary = "The signed-in person's latest 100 conversations, with what they have not read")
    public ApiResponse<List<ConversationView>> mine() {
        return ApiResponse.ok(messages.mine());
    }

    @PostMapping
    @Operation(summary = "Write to a colleague, or start a group with a subject")
    public ResponseEntity<ApiResponse<ConversationView>> start(@Valid @RequestBody MessageDtos.StartRequest r) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(messages.start(r), "Message sent"));
    }

    @GetMapping("/{id}")
    public ApiResponse<ConversationView> conversation(@PathVariable UUID id) {
        return ApiResponse.ok(messages.conversation(id));
    }

    @GetMapping("/{id}/messages")
    @Operation(summary = "Fifty messages, oldest first: the newest, those before a number, or those after one")
    public ApiResponse<List<MessageView>> messages(@PathVariable UUID id, @RequestParam(required = false) Long before,
                                                   @RequestParam(required = false) Long after) {
        return ApiResponse.ok(messages.messages(id, before, after));
    }

    @PostMapping("/{id}/messages")
    public ResponseEntity<ApiResponse<MessageView>> send(@PathVariable UUID id, @Valid @RequestBody MessageDtos.SendRequest r) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(messages.send(id, r), "Message sent"));
    }

    @PostMapping("/{id}/read")
    @Operation(summary = "Mark as read up to a message's number")
    public ApiResponse<Void> read(@PathVariable UUID id, @Valid @RequestBody MessageDtos.ReadRequest r) {
        messages.read(id, r.upTo());
        return ApiResponse.ok(null);
    }
}
