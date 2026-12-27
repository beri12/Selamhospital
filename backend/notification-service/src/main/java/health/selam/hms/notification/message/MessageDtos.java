package health.selam.hms.notification.message;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class MessageDtos {

    /** One person and no subject is a direct conversation; otherwise it is a group and needs a subject. */
    public record StartRequest(@NotEmpty @Size(max = 30) List<@NotNull UUID> participantIds,
                               @Size(max = 120) String subject,
                               @NotBlank @Size(max = 4000) String body, UUID patientId) {}

    public record SendRequest(@NotBlank @Size(max = 4000) String body, UUID patientId) {}

    public record ReadRequest(@Min(0) long upTo) {}

    public record MessageView(UUID id, long seq, UUID senderId, String senderName, String body, UUID patientId,
                              Instant sentAt) {}

    /** lastReadSeq tells the sender who has read what. */
    public record ParticipantView(UUID id, String fullName, List<String> roles, boolean working, long lastReadSeq) {}

    public record ConversationView(UUID id, String subject, boolean direct, List<ParticipantView> participants,
                                   MessageView lastMessage, long unread, Instant lastMessageAt) {}

    private MessageDtos() {}
}
