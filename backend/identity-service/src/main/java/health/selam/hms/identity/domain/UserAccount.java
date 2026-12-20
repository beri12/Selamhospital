package health.selam.hms.identity.domain;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * A person who signs in. The lockout and status rules live here so that every
 * path that authenticates a user applies them the same way.
 */
@Entity
@Table(name = "users")
public class UserAccount {

    @Id
    private UUID id;

    @Column(name = "organization_id", nullable = false, updatable = false)
    private UUID organizationId;

    @Column(name = "username", nullable = false, length = 160)
    private String username;

    @Column(name = "email", length = 255)
    private String email;

    @Column(name = "phone", length = 30)
    private String phone;

    @Column(name = "full_name", nullable = false, length = 200)
    private String fullName;

    @Column(name = "password_hash", length = 255)
    private String passwordHash;

    @Column(name = "external_subject", length = 255)
    private String externalSubject;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 30)
    private UserStatus status;

    @Column(name = "must_change_password", nullable = false)
    private boolean mustChangePassword;

    @Column(name = "last_login_at")
    private Instant lastLoginAt;

    @Column(name = "failed_attempts", nullable = false)
    private int failedAttempts;

    @Column(name = "locked_until")
    private Instant lockedUntil;

    @Column(name = "password_changed_at")
    private Instant passwordChangedAt;

    @Column(name = "mfa_required_since")
    private Instant mfaRequiredSince;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    @ManyToMany(fetch = FetchType.EAGER)
    @JoinTable(name = "user_roles",
            joinColumns = @JoinColumn(name = "user_id"),
            inverseJoinColumns = @JoinColumn(name = "role_id"))
    private Set<Role> roles = new HashSet<>();

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "user_facility_access", joinColumns = @JoinColumn(name = "user_id"))
    private Set<FacilityAssignment> facilities = new HashSet<>();

    protected UserAccount() {}

    public static UserAccount create(UUID id, UUID organizationId, String username, String fullName,
                                     String email, String phone, String passwordHash) {
        UserAccount u = new UserAccount();
        u.id = id;
        u.organizationId = organizationId;
        u.username = normaliseUsername(username);
        u.fullName = fullName;
        u.email = email;
        u.phone = phone;
        u.passwordHash = passwordHash;
        u.status = UserStatus.ACTIVE;
        u.mustChangePassword = true;
        u.createdAt = Instant.now();
        u.updatedAt = u.createdAt;
        return u;
    }

    public static String normaliseUsername(String username) {
        return username == null ? null : username.trim().toLowerCase();
    }

    /** Why this account may not sign in right now, or empty if it may. */
    public Optional<String> signInBlocker(Instant now) {
        if (status == UserStatus.SUSPENDED) return Optional.of("ACCOUNT_SUSPENDED");
        if (status == UserStatus.CLOSED) return Optional.of("ACCOUNT_CLOSED");
        if (status == UserStatus.PENDING) return Optional.of("ACCOUNT_NOT_ACTIVATED");
        if (lockedUntil != null && lockedUntil.isAfter(now)) return Optional.of("ACCOUNT_LOCKED");
        return Optional.empty();
    }

    /** Counts a failed attempt and locks the account once the limit is reached. */
    public boolean recordFailedAttempt(Instant now, int maxAttempts, Duration lockDuration) {
        failedAttempts++;
        updatedAt = now;
        if (failedAttempts >= maxAttempts) {
            lockedUntil = now.plus(lockDuration);
            failedAttempts = 0;
            return true;
        }
        return false;
    }

    /**
     * When the user was first found to need an authenticator without one. Set
     * once and kept, so removing an authenticator does not buy a new grace period.
     */
    public Instant mfaRequiredSince(Instant now) {
        if (mfaRequiredSince == null) {
            mfaRequiredSince = now;
            updatedAt = now;
        }
        return mfaRequiredSince;
    }

    public void recordSuccessfulSignIn(Instant now) {
        failedAttempts = 0;
        lockedUntil = null;
        lastLoginAt = now;
        updatedAt = now;
    }

    public void changePassword(String newHash, Instant now) {
        passwordHash = newHash;
        mustChangePassword = false;
        passwordChangedAt = now;
        updatedAt = now;
    }

    /** An administrator reset: the user must choose a new password at the next sign-in. */
    public void resetPassword(String temporaryHash, Instant now) {
        passwordHash = temporaryHash;
        mustChangePassword = true;
        failedAttempts = 0;
        lockedUntil = null;
        passwordChangedAt = now;
        updatedAt = now;
    }

    public void suspend(Instant now) {
        status = UserStatus.SUSPENDED;
        updatedAt = now;
    }

    public void activate(Instant now) {
        status = UserStatus.ACTIVE;
        failedAttempts = 0;
        lockedUntil = null;
        updatedAt = now;
    }

    public void unlock(Instant now) {
        failedAttempts = 0;
        lockedUntil = null;
        updatedAt = now;
    }

    public void updateProfile(String fullName, String email, String phone, Instant now) {
        this.fullName = fullName;
        this.email = email;
        this.phone = phone;
        this.updatedAt = now;
    }

    public void replaceRoles(Set<Role> newRoles) {
        roles.clear();
        roles.addAll(newRoles);
    }

    public void replaceFacilities(Set<UUID> facilityIds, UUID primary) {
        facilities.clear();
        for (UUID f : facilityIds) {
            facilities.add(new FacilityAssignment(f, f.equals(primary)));
        }
    }

    public boolean hasFacility(UUID facilityId) {
        return facilities.stream().anyMatch(f -> f.getFacilityId().equals(facilityId));
    }

    public Optional<UUID> primaryFacility() {
        return facilities.stream().filter(FacilityAssignment::isPrimary)
                .map(FacilityAssignment::getFacilityId).findFirst()
                .or(() -> facilities.stream().map(FacilityAssignment::getFacilityId).sorted().findFirst());
    }

    public Set<String> roleCodes() {
        return roles.stream().map(Role::getCode).collect(Collectors.toCollection(LinkedHashSet::new));
    }

    public Set<String> permissionCodes() {
        return roles.stream().flatMap(r -> r.getPermissions().stream()).map(Permission::getCode)
                .collect(Collectors.toCollection(java.util.TreeSet::new));
    }

    public Set<UUID> facilityIds() {
        return facilities.stream().map(FacilityAssignment::getFacilityId)
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    public UUID getId() { return id; }
    public UUID getOrganizationId() { return organizationId; }
    public String getUsername() { return username; }
    public String getEmail() { return email; }
    public String getPhone() { return phone; }
    public String getFullName() { return fullName; }
    public String getPasswordHash() { return passwordHash; }
    public UserStatus getStatus() { return status; }
    public boolean isMustChangePassword() { return mustChangePassword; }
    public Instant getLastLoginAt() { return lastLoginAt; }
    public Instant getLockedUntil() { return lockedUntil; }
    public Instant getCreatedAt() { return createdAt; }
    public Set<Role> getRoles() { return roles; }
    public Set<FacilityAssignment> getFacilities() { return facilities; }
}
