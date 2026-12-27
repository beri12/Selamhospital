package health.selam.hms.notification.message;

import health.selam.hms.common.audit.Audited;
import health.selam.hms.common.error.ConflictException;
import health.selam.hms.common.error.DomainException;
import health.selam.hms.common.error.NotFoundException;
import health.selam.hms.common.patient.PatientDirectory;
import health.selam.hms.common.tenant.TenantContext;
import health.selam.hms.notification.message.MessageDtos.ConversationView;
import health.selam.hms.notification.message.MessageDtos.MessageView;
import health.selam.hms.notification.message.MessageDtos.ParticipantView;
import health.selam.hms.notification.message.MessageStore.Conversation;
import health.selam.hms.notification.message.MessageStore.Participant;
import health.selam.hms.notification.staff.Colleague;
import health.selam.hms.notification.staff.Colleagues;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Messages between staff. A conversation belongs to the people in it: they
 * read it wherever they are working, and nobody else does, administrators
 * included. The people are chosen when it starts and do not change, so what
 * was written is never shown to someone its author did not write to.
 *
 * A message may point at a patient the sender may open. Only the identifier
 * is kept; the reader's screen asks the patient service for the name, under
 * the reader's own rules.
 */
@Service
public class MessageService {

    static final int CONVERSATIONS = 100;
    static final int PAGE = 50;

    private final MessageStore store;
    private final Colleagues colleagues;
    private final PatientDirectory patients;
    private final Clock clock;

    public MessageService(MessageStore store, Colleagues colleagues, PatientDirectory patients, Clock clock) {
        this.store = store;
        this.colleagues = colleagues;
        this.patients = patients;
        this.clock = clock;
    }

    @Transactional
    @Audited(action = "CONVERSATION_START", resourceType = "conversation")
    public ConversationView start(MessageDtos.StartRequest r) {
        TenantContext.Principal p = colleagues.meAtOpenBranch("Messages cannot be started there.");
        Set<UUID> others = new LinkedHashSet<>(r.participantIds());
        others.remove(p.userId());
        if (others.isEmpty()) {
            throw new DomainException("NO_RECIPIENT", "Choose who to write to.", HttpStatus.BAD_REQUEST);
        }
        colleagues.requireHere(p, others);
        String subject = r.subject() == null || r.subject().isBlank() ? null : r.subject().trim();
        if (others.size() > 1 && subject == null) {
            throw new DomainException("SUBJECT_REQUIRED", "Give the group a subject.", HttpStatus.BAD_REQUEST);
        }
        checkPatient(r.patientId());
        UUID id = subject == null
                ? store.direct(p.organizationId(), p.userId(), others.iterator().next(), p.userId(), now())
                : store.group(p.organizationId(), subject, p.userId(), now());
        store.join(id, p.userId());
        others.forEach(o -> store.join(id, o));
        store.append(id, p.userId(), Colleagues.name(), r.body().trim(), r.patientId(), now());
        return views(p, store.one(p.organizationId(), p.userId(), id)).get(0);
    }

    @Transactional
    @Audited(action = "MESSAGE_SEND", resourceType = "conversation")
    public MessageView send(UUID conversationId, MessageDtos.SendRequest r) {
        TenantContext.Principal p = colleagues.me();
        ConversationView c = views(p, List.of(require(p, conversationId))).get(0);
        if (c.participants().stream().noneMatch(o -> o.working() && !o.id().equals(p.userId()))) {
            throw new ConflictException("RECIPIENT_LEFT", "Nobody else in this conversation still works here, so the "
                    + "message would not be read.");
        }
        checkPatient(r.patientId());
        return store.append(conversationId, p.userId(), Colleagues.name(), r.body().trim(), r.patientId(), now());
    }

    @Transactional
    public List<ConversationView> mine() {
        TenantContext.Principal p = colleagues.me();
        return views(p, store.of(p.organizationId(), p.userId(), CONVERSATIONS));
    }

    @Transactional
    public ConversationView conversation(UUID id) {
        TenantContext.Principal p = colleagues.me();
        return views(p, List.of(require(p, id))).get(0);
    }

    @Transactional
    public List<MessageView> messages(UUID conversationId, Long before, Long after) {
        TenantContext.Principal p = colleagues.me();
        require(p, conversationId);
        return after != null ? store.after(conversationId, after, PAGE) : store.page(conversationId, before, PAGE);
    }

    @Transactional
    public void read(UUID conversationId, long upTo) {
        TenantContext.Principal p = colleagues.me();
        require(p, conversationId);
        store.read(conversationId, p.userId(), upTo);
    }

    /** Someone else's conversation and one that does not exist are the same answer. */
    private Conversation require(TenantContext.Principal p, UUID id) {
        return store.one(p.organizationId(), p.userId(), id).stream().findFirst()
                .orElseThrow(() -> new NotFoundException("CONVERSATION_NOT_FOUND", "No such conversation."));
    }

    private void checkPatient(UUID patientId) {
        if (patientId != null) {
            patients.requireVisible(patientId);
        }
    }

    private List<ConversationView> views(TenantContext.Principal p, List<Conversation> conversations) {
        Map<UUID, List<Participant>> people = store.participants(conversations.stream().map(Conversation::id).toList())
                .stream().collect(Collectors.groupingBy(Participant::conversationId));
        Map<UUID, Colleague> names = colleagues.named(p.organizationId(), people.values().stream()
                .flatMap(List::stream).map(Participant::userId).collect(Collectors.toSet()));
        return conversations.stream().map(c -> new ConversationView(c.id(), c.subject(), c.direct(),
                people.get(c.id()).stream().map(x -> participant(x, names.get(x.userId())))
                        .sorted(Comparator.comparing(ParticipantView::fullName)).toList(),
                c.last(), c.unread(), c.lastMessageAt())).toList();
    }

    private static ParticipantView participant(Participant x, Colleague c) {
        return c == null ? new ParticipantView(x.userId(), "Unknown", List.of(), false, x.lastReadSeq())
                : new ParticipantView(x.userId(), c.fullName(), c.roles(), c.working(), x.lastReadSeq());
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
