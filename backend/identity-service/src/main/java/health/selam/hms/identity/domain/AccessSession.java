package health.selam.hms.identity.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** One sign-in on one device. Ending it revokes every refresh token issued under it. */
@Entity
@Table(name = "access_sessions")
public class AccessSession {

    @Id
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "organization_id")
    private UUID organizationId;

    @Column(name = "facility_id")
    private UUID facilityId;

    @Column(name = "device_id", length = 120)
    private String deviceId;

    @Column(name = "ip_address", length = 60)
    private String ipAddress;

    @Column(name = "user_agent", length = 255)
    private String userAgent;

    @Column(name = "mfa_verified", nullable = false)
    private boolean mfaVerified;

    @Column(name = "started_at", nullable = false)
    private Instant startedAt;

    @Column(name = "last_seen_at", nullable = false)
    private Instant lastSeenAt;

    @Column(name = "ended_at")
    private Instant endedAt;

    @Column(name = "end_reason", length = 40)
    private String endReason;

    protected AccessSession() {}

    public AccessSession(UUID id, UUID userId, UUID organizationId, UUID facilityId, String deviceId,
                         String ipAddress, String userAgent, boolean mfaVerified, Instant now) {
        this.id = id;
        this.userId = userId;
        this.organizationId = organizationId;
        this.facilityId = facilityId;
        this.deviceId = deviceId;
        this.ipAddress = ipAddress;
        this.userAgent = userAgent;
        this.mfaVerified = mfaVerified;
        this.startedAt = now;
        this.lastSeenAt = now;
    }

    public boolean isActive() { return endedAt == null; }

    public void touch(Instant now) { lastSeenAt = now; }

    /** The user proved a code in this session, by confirming a new authenticator. */
    public void markMfaVerified() { this.mfaVerified = true; }

    /** The user lost access to the session's facility; the session continues at another, or none. */
    public void moveToFacility(UUID facilityId) { this.facilityId = facilityId; }

    public void end(String reason, Instant now) {
        if (endedAt == null) {
            endedAt = now;
            endReason = reason;
        }
    }

    public UUID getId() { return id; }
    public UUID getUserId() { return userId; }
    public UUID getOrganizationId() { return organizationId; }
    public UUID getFacilityId() { return facilityId; }
    public String getDeviceId() { return deviceId; }
    public String getIpAddress() { return ipAddress; }
    public String getUserAgent() { return userAgent; }
    public boolean isMfaVerified() { return mfaVerified; }
    public Instant getStartedAt() { return startedAt; }
    public Instant getLastSeenAt() { return lastSeenAt; }
    public Instant getEndedAt() { return endedAt; }
    public String getEndReason() { return endReason; }
}
