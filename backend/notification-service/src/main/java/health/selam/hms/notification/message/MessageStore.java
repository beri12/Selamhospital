package health.selam.hms.notification.message;

import health.selam.hms.notification.message.MessageDtos.MessageView;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/** Every read goes through the participants, so nobody else's conversation can be reached. */
@Repository
public class MessageStore {

    public record Conversation(UUID id, String subject, boolean direct, Instant lastMessageAt, long unread, MessageView last) {}

    public record Participant(UUID conversationId, UUID userId, long lastReadSeq) {}

    private static final RowMapper<MessageView> MESSAGE = (rs, n) -> message(rs);

    private static final String MINE = """
            SELECT c.id AS cid, c.subject, c.direct_key IS NOT NULL AS direct, c.last_message_at,
                   (SELECT count(*) FROM messages u WHERE u.conversation_id = c.id AND u.seq > me.last_read_seq
                      AND u.sender_id <> :me) AS unread, m.*
            FROM conversation_participants me
            JOIN conversations c ON c.id = me.conversation_id AND c.organization_id = :org
            JOIN messages m ON m.conversation_id = c.id AND m.seq = c.last_seq
            WHERE me.user_id = :me""";

    private final NamedParameterJdbcTemplate jdbc;

    public MessageStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** The conversation two people share, made on first use. Two starting at once get the same one. */
    public UUID direct(UUID organizationId, UUID a, UUID b, UUID by, Instant at) {
        String key = a.toString().compareTo(b.toString()) < 0 ? a + ":" + b : b + ":" + a;
        insert(organizationId, null, key, by, at);
        return jdbc.queryForObject("SELECT id FROM conversations WHERE direct_key = :key AND organization_id = :org",
                new MapSqlParameterSource("key", key).addValue("org", organizationId), UUID.class);
    }

    public UUID group(UUID organizationId, String subject, UUID by, Instant at) {
        return insert(organizationId, subject, null, by, at);
    }

    private UUID insert(UUID organizationId, String subject, String key, UUID by, Instant at) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO conversations (id, organization_id, subject, direct_key, last_message_at, created_by, created_at)
                VALUES (:id, :org, :subject, :key, :at, :by, :at) ON CONFLICT (direct_key) DO NOTHING""",
                new MapSqlParameterSource("id", id).addValue("org", organizationId).addValue("subject", subject)
                        .addValue("key", key).addValue("by", by).addValue("at", Timestamp.from(at)));
        return id;
    }

    public void join(UUID conversationId, UUID userId) {
        jdbc.update("INSERT INTO conversation_participants (conversation_id, user_id) VALUES (:c, :u) ON CONFLICT DO NOTHING",
                new MapSqlParameterSource("c", conversationId).addValue("u", userId));
    }

    /** The update locks the conversation, so its messages are numbered in the order they commit. */
    public MessageView append(UUID conversationId, UUID senderId, String senderName, String body, UUID patientId, Instant at) {
        Long seq = jdbc.queryForObject("""
                UPDATE conversations SET last_seq = last_seq + 1, last_message_at = :at WHERE id = :c RETURNING last_seq""",
                new MapSqlParameterSource("c", conversationId).addValue("at", Timestamp.from(at)), Long.class);
        MessageView m = new MessageView(UUID.randomUUID(), seq, senderId, senderName, body, patientId, at);
        jdbc.update("""
                INSERT INTO messages (id, conversation_id, seq, sender_id, sender_name, body, patient_id, sent_at)
                VALUES (:id, :c, :seq, :sender, :name, :body, :patient, :at)""",
                new MapSqlParameterSource("id", m.id()).addValue("c", conversationId).addValue("seq", seq)
                        .addValue("sender", senderId).addValue("name", senderName).addValue("body", body)
                        .addValue("patient", patientId).addValue("at", Timestamp.from(at)));
        return m;
    }

    /** The person's conversations, the latest first. */
    public List<Conversation> of(UUID organizationId, UUID me, int limit) {
        return jdbc.query(MINE + " ORDER BY c.last_message_at DESC, c.id LIMIT :limit",
                new MapSqlParameterSource("org", organizationId).addValue("me", me).addValue("limit", limit),
                MessageStore::conversation);
    }

    public List<Conversation> one(UUID organizationId, UUID me, UUID conversationId) {
        return jdbc.query(MINE + " AND c.id = :c", new MapSqlParameterSource("org", organizationId)
                .addValue("me", me).addValue("c", conversationId), MessageStore::conversation);
    }

    public List<Participant> participants(Collection<UUID> conversationIds) {
        return conversationIds.isEmpty() ? List.of() : jdbc.query(
                "SELECT * FROM conversation_participants WHERE conversation_id IN (:ids)",
                new MapSqlParameterSource("ids", conversationIds), (rs, n) -> new Participant(
                        rs.getObject("conversation_id", UUID.class), rs.getObject("user_id", UUID.class),
                        rs.getLong("last_read_seq")));
    }

    /** Up to limit messages, oldest first: those just before a number, or the newest. */
    public List<MessageView> page(UUID conversationId, Long before, int limit) {
        return jdbc.query("""
                SELECT * FROM (SELECT * FROM messages WHERE conversation_id = :c AND seq < :before
                               ORDER BY seq DESC LIMIT :limit) m ORDER BY seq""",
                new MapSqlParameterSource("c", conversationId).addValue("before", before == null ? Long.MAX_VALUE : before)
                        .addValue("limit", limit), MESSAGE);
    }

    /** Up to limit messages after a number, oldest first. */
    public List<MessageView> after(UUID conversationId, long after, int limit) {
        return jdbc.query("SELECT * FROM messages WHERE conversation_id = :c AND seq > :after ORDER BY seq LIMIT :limit",
                new MapSqlParameterSource("c", conversationId).addValue("after", after).addValue("limit", limit), MESSAGE);
    }

    /** Never moves back, and never past the last message there is. */
    public void read(UUID conversationId, UUID me, long upTo) {
        jdbc.update("""
                UPDATE conversation_participants p SET last_read_seq = LEAST(:upTo, c.last_seq) FROM conversations c
                WHERE c.id = p.conversation_id AND p.conversation_id = :c AND p.user_id = :me
                  AND p.last_read_seq < LEAST(:upTo, c.last_seq)""",
                new MapSqlParameterSource("c", conversationId).addValue("me", me).addValue("upTo", upTo));
    }

    private static Conversation conversation(ResultSet rs, int n) throws SQLException {
        return new Conversation(rs.getObject("cid", UUID.class), rs.getString("subject"), rs.getBoolean("direct"),
                rs.getTimestamp("last_message_at").toInstant(), rs.getLong("unread"), message(rs));
    }

    private static MessageView message(ResultSet rs) throws SQLException {
        return new MessageView(rs.getObject("id", UUID.class), rs.getLong("seq"), rs.getObject("sender_id", UUID.class),
                rs.getString("sender_name"), rs.getString("body"), rs.getObject("patient_id", UUID.class),
                rs.getTimestamp("sent_at").toInstant());
    }
}
