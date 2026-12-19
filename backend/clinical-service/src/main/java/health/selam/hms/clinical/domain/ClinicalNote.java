package health.selam.hms.clinical.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * Notes are versioned and append only. An edit writes a new row with the next
 * version and a link to the one it supersedes, so the record of what was known
 * at the time of a decision survives.
 */
@Entity
@Table(name = "clinical_notes")
public class ClinicalNote {

    @Id
    private UUID id;

    @Column(name = "encounter_id", nullable = false)
    private UUID encounterId;

    @Column(name = "organization_id", nullable = false)
    private UUID organizationId;

    @Enumerated(EnumType.STRING)
    @Column(name = "note_type", nullable = false, length = 40)
    private NoteType noteType;

    @Column(name = "content", nullable = false, columnDefinition = "text")
    private String content;

    @Column(name = "note_version", nullable = false)
    private int noteVersion;

    @Column(name = "supersedes_id")
    private UUID supersedesId;

    @Column(name = "author_id", nullable = false)
    private UUID authorId;

    @Column(name = "ai_assisted", nullable = false)
    private boolean aiAssisted;

    @Column(name = "ai_model_version", length = 80)
    private String aiModelVersion;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected ClinicalNote() {}

    public static ClinicalNote first(UUID id, UUID encounterId, UUID organizationId, NoteType type,
                                     String content, UUID authorId, boolean aiAssisted, String modelVersion) {
        ClinicalNote n = new ClinicalNote();
        n.id = id;
        n.encounterId = encounterId;
        n.organizationId = organizationId;
        n.noteType = type;
        n.content = content;
        n.noteVersion = 1;
        n.authorId = authorId;
        n.aiAssisted = aiAssisted;
        n.aiModelVersion = modelVersion;
        n.createdAt = Instant.now();
        return n;
    }

    public ClinicalNote supersedeWith(UUID newId, String newContent, UUID authorId) {
        ClinicalNote n = new ClinicalNote();
        n.id = newId;
        n.encounterId = this.encounterId;
        n.organizationId = this.organizationId;
        n.noteType = this.noteType;
        n.content = newContent;
        n.noteVersion = this.noteVersion + 1;
        n.supersedesId = this.id;
        n.authorId = authorId;
        n.aiAssisted = false;
        n.createdAt = Instant.now();
        return n;
    }

    public UUID getId() { return id; }
    public UUID getEncounterId() { return encounterId; }
    public NoteType getNoteType() { return noteType; }
    public String getContent() { return content; }
    public int getNoteVersion() { return noteVersion; }
    public UUID getSupersedesId() { return supersedesId; }
    public UUID getAuthorId() { return authorId; }
    public boolean isAiAssisted() { return aiAssisted; }
    public String getAiModelVersion() { return aiModelVersion; }
    public Instant getCreatedAt() { return createdAt; }
}
