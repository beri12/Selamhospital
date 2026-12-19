package health.selam.hms.organization.domain;

import jakarta.persistence.Column;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;

/**
 * Columns shared by the organisation's structural records: tenancy, status,
 * optimistic locking and who changed the record last.
 */
@MappedSuperclass
public abstract class TrackedEntity {

    @Id
    private UUID id;

    @Column(name = "organization_id", nullable = false, updatable = false)
    private UUID organizationId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private RecordStatus status = RecordStatus.ACTIVE;

    @Version
    private long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "created_by", nullable = false, updatable = false)
    private UUID createdBy;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "updated_by", nullable = false)
    private UUID updatedBy;

    protected TrackedEntity() {}

    protected TrackedEntity(UUID id, UUID organizationId, UUID actor, Instant now) {
        this.id = id;
        this.organizationId = organizationId;
        this.createdAt = now;
        this.createdBy = actor;
        this.updatedAt = now;
        this.updatedBy = actor;
    }

    public void touch(UUID actor, Instant now) {
        this.updatedBy = actor;
        this.updatedAt = now;
    }

    public void changeStatus(RecordStatus status, UUID actor, Instant now) {
        this.status = status;
        touch(actor, now);
    }

    public boolean isActive() {
        return status == RecordStatus.ACTIVE;
    }

    public UUID getId() { return id; }
    public UUID getOrganizationId() { return organizationId; }
    public RecordStatus getStatus() { return status; }
    public long getVersion() { return version; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
