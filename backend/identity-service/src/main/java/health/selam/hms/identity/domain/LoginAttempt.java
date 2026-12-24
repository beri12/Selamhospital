package health.selam.hms.identity.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** Every sign-in attempt, successful or not. The password is never part of it. */
@Entity
@Table(name = "login_attempts")
public class LoginAttempt {

    @Id
    private UUID id;

    @Column(name = "organization_id")
    private UUID organizationId;

    @Column(name = "user_id")
    private UUID userId;

    @Column(name = "username", nullable = false, length = 160)
    private String username;

    @Column(name = "successful", nullable = false)
    private boolean successful;

    @Column(name = "failure_reason", length = 60)
    private String failureReason;

    @Column(name = "ip_address", length = 60)
    private String ipAddress;

    @Column(name = "user_agent", length = 255)
    private String userAgent;

    @Column(name = "attempted_at", nullable = false)
    private Instant attemptedAt;

    protected LoginAttempt() {}

    public LoginAttempt(UUID organizationId, UUID userId, String username, boolean successful,
                        String failureReason, String ipAddress, String userAgent, Instant at) {
        this.id = UUID.randomUUID();
        this.organizationId = organizationId;
        this.userId = userId;
        this.username = username == null ? "" : truncate(username, 160);
        this.successful = successful;
        this.failureReason = failureReason;
        this.ipAddress = truncate(ipAddress, 60);
        this.userAgent = truncate(userAgent, 255);
        this.attemptedAt = at;
    }

    private static String truncate(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }

    public UUID getId() { return id; }
    public boolean isSuccessful() { return successful; }
    public String getFailureReason() { return failureReason; }
    public String getIpAddress() { return ipAddress; }
    public String getUserAgent() { return userAgent; }
    public Instant getAttemptedAt() { return attemptedAt; }
}
