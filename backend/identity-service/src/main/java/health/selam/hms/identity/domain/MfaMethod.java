package health.selam.hms.identity.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** A second factor. The TOTP secret is stored encrypted, never in the clear. */
@Entity
@Table(name = "mfa_methods")
public class MfaMethod {

    public static final String TOTP = "TOTP";

    @Id
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "method_type", nullable = false, length = 30)
    private String methodType;

    @Column(name = "secret", length = 512)
    private String encryptedSecret;

    @Column(name = "confirmed", nullable = false)
    private boolean confirmed;

    @Column(name = "confirmed_at")
    private Instant confirmedAt;

    @Column(name = "last_used_step")
    private Long lastUsedStep;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected MfaMethod() {}

    public MfaMethod(UUID id, UUID userId, String methodType, String encryptedSecret, Instant now) {
        this.id = id;
        this.userId = userId;
        this.methodType = methodType;
        this.encryptedSecret = encryptedSecret;
        this.createdAt = now;
    }

    /** Starting enrolment again replaces an unconfirmed secret. */
    public void replaceSecret(String encryptedSecret, Instant now) {
        this.encryptedSecret = encryptedSecret;
        this.confirmed = false;
        this.confirmedAt = null;
        this.lastUsedStep = null;
        this.createdAt = now;
    }

    public void confirm(long step, Instant now) {
        confirmed = true;
        confirmedAt = now;
        lastUsedStep = step;
    }

    /** A code is accepted once. A later step than the last one used is required. */
    public boolean acceptStep(long step) {
        if (lastUsedStep != null && step <= lastUsedStep) {
            return false;
        }
        lastUsedStep = step;
        return true;
    }

    public UUID getId() { return id; }
    public UUID getUserId() { return userId; }
    public String getMethodType() { return methodType; }
    public String getEncryptedSecret() { return encryptedSecret; }
    public boolean isConfirmed() { return confirmed; }
}
