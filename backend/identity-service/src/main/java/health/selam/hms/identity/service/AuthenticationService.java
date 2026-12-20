package health.selam.hms.identity.service;

import health.selam.hms.common.error.DomainException;
import health.selam.hms.common.error.NotFoundException;
import health.selam.hms.common.error.UnauthorizedException;
import health.selam.hms.identity.api.dto.AuthDtos;
import health.selam.hms.identity.config.IdentityProperties;
import health.selam.hms.identity.domain.AccessSession;
import health.selam.hms.identity.domain.LoginAttempt;
import health.selam.hms.identity.domain.MfaMethod;
import health.selam.hms.identity.domain.Organization;
import health.selam.hms.identity.domain.RefreshToken;
import health.selam.hms.identity.domain.UserAccount;
import health.selam.hms.identity.repository.IdentityRepositories.LoginAttemptRepository;
import health.selam.hms.identity.repository.IdentityRepositories.MfaRepository;
import health.selam.hms.identity.repository.IdentityRepositories.OrganizationRepository;
import health.selam.hms.identity.repository.IdentityRepositories.RefreshTokenRepository;
import health.selam.hms.identity.repository.IdentityRepositories.SessionRepository;
import health.selam.hms.identity.repository.IdentityRepositories.UserRepository;
import health.selam.hms.identity.security.SecretCipher;
import health.selam.hms.identity.security.Totp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Sign-in, token refresh, sign-out and password changes.
 *
 * Failure paths throw, and the transaction is told not to roll back on those
 * exceptions, because a failed attempt must still be counted and recorded.
 */
@Service
public class AuthenticationService {

    private static final Logger log = LoggerFactory.getLogger(AuthenticationService.class);
    private static final String INVALID_MESSAGE = "The organisation, username or password is not correct.";

    /** Client details recorded with a sign-in. None of it is trusted for a security decision. */
    public record ClientInfo(String ipAddress, String userAgent, String deviceId) {}

    private final OrganizationRepository organizations;
    private final UserRepository users;
    private final SessionRepository sessions;
    private final RefreshTokenRepository refreshTokens;
    private final MfaRepository mfa;
    private final LoginAttemptRepository attempts;
    private final PasswordEncoder passwordEncoder;
    private final PasswordPolicy passwordPolicy;
    private final TokenService tokens;
    private final SecretCipher cipher;
    private final SecurityEvents securityEvents;
    private final IdentityProperties props;
    private final FacilityAccess facilityAccess;
    private final MfaPolicy mfaPolicy;
    private final String dummyHash;

    public AuthenticationService(OrganizationRepository organizations, UserRepository users,
                                 SessionRepository sessions, RefreshTokenRepository refreshTokens,
                                 MfaRepository mfa, LoginAttemptRepository attempts,
                                 PasswordEncoder passwordEncoder, PasswordPolicy passwordPolicy,
                                 TokenService tokens, SecretCipher cipher, SecurityEvents securityEvents,
                                 IdentityProperties props, FacilityAccess facilityAccess, MfaPolicy mfaPolicy) {
        this.organizations = organizations;
        this.users = users;
        this.sessions = sessions;
        this.refreshTokens = refreshTokens;
        this.mfa = mfa;
        this.attempts = attempts;
        this.passwordEncoder = passwordEncoder;
        this.passwordPolicy = passwordPolicy;
        this.tokens = tokens;
        this.cipher = cipher;
        this.securityEvents = securityEvents;
        this.props = props;
        this.facilityAccess = facilityAccess;
        this.mfaPolicy = mfaPolicy;
        // Compared against when the user does not exist, so a missing account
        // costs the same time as a wrong password and cannot be told apart.
        this.dummyHash = passwordEncoder.encode("not-a-real-password-" + UUID.randomUUID());
    }

    @Transactional(noRollbackFor = DomainException.class)
    public AuthDtos.TokenResponse login(AuthDtos.LoginRequest request, ClientInfo client) {
        Instant now = Instant.now();
        UserAccount user = verifyCredentials(request.organizationCode(), request.username(),
                request.password(), client, now);

        if (user.isMustChangePassword()) {
            user.recordSuccessfulSignIn(now);
            attempts.save(attempt(user, false, "PASSWORD_CHANGE_REQUIRED", client, now));
            throw new DomainException("PASSWORD_CHANGE_REQUIRED",
                    "Choose a new password before signing in.", HttpStatus.FORBIDDEN);
        }

        boolean mfaVerified = false;
        Optional<MfaMethod> totp = mfa.findByUserIdAndMethodType(user.getId(), MfaMethod.TOTP)
                .filter(MfaMethod::isConfirmed);
        if (totp.isPresent()) {
            if (request.totpCode() == null) {
                attempts.save(attempt(user, false, "MFA_REQUIRED", client, now));
                throw new UnauthorizedException("MFA_REQUIRED", "Enter the six digit code from your authenticator app.");
            }
            OptionalLong step = Totp.verify(cipher.decrypt(totp.get().getEncryptedSecret()), request.totpCode(), now);
            if (step.isEmpty() || !totp.get().acceptStep(step.getAsLong())) {
                // A wrong code counts towards lockout, otherwise six digits could be guessed.
                boolean locked = user.recordFailedAttempt(now, props.lockout().maxAttempts(), props.lockout().duration());
                attempts.save(attempt(user, false, "MFA_INVALID", client, now));
                if (locked) {
                    securityEvents.record("ACCOUNT_LOCKED", null, user.getOrganizationId(), null, user.getId());
                }
                throw new UnauthorizedException("MFA_INVALID", "That code is not correct or has already been used.");
            }
            mfaVerified = true;
        }

        Set<UUID> workable = facilityAccess.workable(user);
        UUID facilityId = chooseFacility(user, request.facilityId(), workable);
        AccessSession session = sessions.save(new AccessSession(UUID.randomUUID(), user.getId(),
                user.getOrganizationId(), facilityId, client.deviceId(), client.ipAddress(), client.userAgent(),
                mfaVerified, now));
        user.recordSuccessfulSignIn(now);
        attempts.save(attempt(user, true, null, client, now));
        securityEvents.record("SIGN_IN", user.getId(), user.getOrganizationId(), facilityId, user.getId());
        log.info("User {} signed in, session {}", user.getId(), session.getId());

        return issue(user, session, workable, totp.isPresent(), now);
    }

    /**
     * Exchanges a refresh token for a new pair. Roles, permissions and
     * facilities are read again, so an administrator's change, or a facility
     * closing, reaches the user within one access token lifetime.
     */
    @Transactional(noRollbackFor = DomainException.class)
    public AuthDtos.TokenResponse refresh(String presentedToken) {
        Instant now = Instant.now();
        RefreshToken token = refreshTokens.findByTokenHash(TokenService.hash(presentedToken))
                .orElseThrow(AuthenticationService::invalidRefresh);
        AccessSession session = sessions.findById(token.getSessionId()).orElseThrow(AuthenticationService::invalidRefresh);

        if (token.wasAlreadyUsed()) {
            // The token was used once already, so someone holds a copy. End the session for both parties.
            session.end("REFRESH_TOKEN_REUSE", now);
            refreshTokens.revokeSession(session.getId(), now);
            securityEvents.record("REFRESH_TOKEN_REUSE", null, session.getOrganizationId(),
                    session.getFacilityId(), session.getUserId());
            log.warn("Refresh token reuse on session {}; session revoked", session.getId());
            throw invalidRefresh();
        }
        if (token.isRevoked() || token.isExpired(now) || !session.isActive()) {
            throw invalidRefresh();
        }

        UserAccount user = users.findById(token.getUserId()).orElseThrow(AuthenticationService::invalidRefresh);
        Optional<Organization> organization = organizations.findById(user.getOrganizationId());
        if (user.signInBlocker(now).isPresent() || organization.isEmpty() || !organization.get().isActive()) {
            session.end("ACCOUNT_BLOCKED", now);
            refreshTokens.revokeSession(session.getId(), now);
            throw invalidRefresh();
        }

        token.markRotated(now);
        session.touch(now);
        Set<UUID> workable = facilityAccess.workable(user);
        if (session.getFacilityId() != null && !workable.contains(session.getFacilityId())) {
            // The facility was withdrawn or closed since sign-in. The session
            // continues at the primary facility, or another the user still has.
            UUID from = session.getFacilityId();
            UUID to = facilityAccess.defaultFacility(user, workable).orElse(null);
            session.moveToFacility(to);
            securityEvents.record("FACILITY_WITHDRAWN", user.getId(), user.getOrganizationId(), to, user.getId());
            log.info("Session {} moved from facility {} to {}: no longer workable", session.getId(), from, to);
        }
        boolean enrolled = mfa.findByUserIdAndMethodType(user.getId(), MfaMethod.TOTP)
                .filter(MfaMethod::isConfirmed).isPresent();
        return issue(user, session, workable, enrolled, now);
    }

    /**
     * Moves a session to another facility the user is assigned to and issues a
     * new token pair for it. The session's earlier refresh tokens are revoked, so
     * only the new pair carries the session on.
     */
    @Transactional
    public AuthDtos.TokenResponse switchFacility(UUID userId, UUID organizationId, UUID sessionId, UUID facilityId) {
        Instant now = Instant.now();
        AccessSession session = sessions.findByIdAndUserId(sessionId, userId)
                .filter(AccessSession::isActive)
                .orElseThrow(() -> new UnauthorizedException("SESSION_ENDED", "This session has ended. Sign in again."));
        UserAccount user = users.findByIdAndOrganizationId(userId, organizationId)
                .orElseThrow(() -> new UnauthorizedException("SESSION_ENDED", "This session has ended. Sign in again."));
        if (user.signInBlocker(now).isPresent()) {
            throw new UnauthorizedException("SESSION_ENDED", "This session has ended. Sign in again.");
        }
        Set<UUID> workable = facilityAccess.workable(user);
        facilityAccess.requireWorkable(user, facilityId, workable);
        UUID from = session.getFacilityId();
        refreshTokens.revokeSession(session.getId(), now);
        session.moveToFacility(facilityId);
        session.touch(now);
        securityEvents.record("FACILITY_SWITCH", userId, organizationId, facilityId, userId);
        log.info("Session {} moved from facility {} to {}", session.getId(), from, facilityId);
        boolean enrolled = mfa.findByUserIdAndMethodType(user.getId(), MfaMethod.TOTP)
                .filter(MfaMethod::isConfirmed).isPresent();
        return issue(user, session, workable, enrolled, now);
    }

    @Transactional
    public void logout(UUID userId, UUID sessionId) {
        Instant now = Instant.now();
        sessions.findByIdAndUserId(sessionId, userId).ifPresent(session -> {
            session.end("SIGNED_OUT", now);
            refreshTokens.revokeSession(session.getId(), now);
            securityEvents.record("SIGN_OUT", userId, session.getOrganizationId(), session.getFacilityId(), userId);
        });
    }

    /** A signed-in user changes their own password. Every other session is ended. */
    @Transactional(noRollbackFor = UnauthorizedException.class)
    public void changePassword(UUID userId, UUID organizationId, UUID currentSessionId,
                               AuthDtos.ChangePasswordRequest request) {
        Instant now = Instant.now();
        UserAccount user = users.findByIdAndOrganizationId(userId, organizationId)
                .orElseThrow(() -> new NotFoundException("USER_NOT_FOUND", "No such user."));
        if (!passwordEncoder.matches(request.currentPassword(), user.getPasswordHash())) {
            boolean locked = user.recordFailedAttempt(now, props.lockout().maxAttempts(), props.lockout().duration());
            if (locked) {
                endAllSessions(user.getId(), null, "ACCOUNT_LOCKED", now);
            }
            throw new UnauthorizedException("INVALID_CREDENTIALS", "The current password is not correct.");
        }
        setNewPassword(user, request.newPassword(), now);
        endAllSessions(user.getId(), currentSessionId, "PASSWORD_CHANGED", now);
        securityEvents.record("PASSWORD_CHANGED", userId, organizationId, null, userId);
    }

    /** Completes a sign-in that was refused because a new password is required. */
    @Transactional(noRollbackFor = DomainException.class)
    public void changeExpiredPassword(AuthDtos.ExpiredPasswordChangeRequest request, ClientInfo client) {
        Instant now = Instant.now();
        UserAccount user = verifyCredentials(request.organizationCode(), request.username(),
                request.currentPassword(), client, now);
        if (passwordEncoder.matches(request.newPassword(), user.getPasswordHash())) {
            throw new DomainException("PASSWORD_REUSED", "Choose a password different from the current one.",
                    HttpStatus.BAD_REQUEST);
        }
        setNewPassword(user, request.newPassword(), now);
        endAllSessions(user.getId(), null, "PASSWORD_CHANGED", now);
        securityEvents.record("PASSWORD_CHANGED", user.getId(), user.getOrganizationId(), null, user.getId());
    }

    @Transactional(readOnly = true)
    public AuthDtos.UserProfile profile(UUID userId, UUID organizationId, UUID facilityId, UUID sessionId) {
        UserAccount user = users.findByIdAndOrganizationId(userId, organizationId)
                .orElseThrow(() -> new NotFoundException("USER_NOT_FOUND", "No such user."));
        boolean enrolled = mfa.findByUserIdAndMethodType(userId, MfaMethod.TOTP)
                .filter(MfaMethod::isConfirmed).isPresent();
        boolean verified = sessions.findByIdAndUserId(sessionId, userId).map(AccessSession::isMfaVerified)
                .orElse(false);
        MfaPolicy.Decision mfaDecision = mfaPolicy.decide(user, enrolled, verified, Instant.now());
        return profile(user, facilityAccess.workable(user), facilityId, sessionId, enrolled, mfaDecision);
    }

    @Transactional(readOnly = true)
    public List<AuthDtos.SessionView> activeSessions(UUID userId, UUID currentSessionId) {
        return sessions.findByUserIdAndEndedAtIsNullOrderByStartedAtDesc(userId).stream()
                .map(s -> view(s, currentSessionId))
                .toList();
    }

    @Transactional
    public void endSession(UUID userId, UUID sessionId, String reason) {
        Instant now = Instant.now();
        AccessSession session = sessions.findByIdAndUserId(sessionId, userId)
                .orElseThrow(() -> new NotFoundException("SESSION_NOT_FOUND", "No such session."));
        session.end(reason, now);
        refreshTokens.revokeSession(sessionId, now);
    }

    /** Ends every session of a user, except optionally one. Used on suspension and password change. */
    @Transactional
    public void endAllSessions(UUID userId, UUID except, String reason, Instant now) {
        List<AccessSession> active = sessions.findByUserIdAndEndedAtIsNullOrderByStartedAtDesc(userId);
        Set<UUID> ended = active.stream()
                .filter(s -> !s.getId().equals(except))
                .peek(s -> s.end(reason, now))
                .map(AccessSession::getId)
                .collect(Collectors.toSet());
        if (!ended.isEmpty()) {
            refreshTokens.revokeSessions(ended, now);
        }
    }

    public static AuthDtos.SessionView view(AccessSession s, UUID currentSessionId) {
        return new AuthDtos.SessionView(s.getId(), s.getFacilityId(), s.getDeviceId(), s.getIpAddress(),
                s.getUserAgent(), s.isMfaVerified(), s.getStartedAt(), s.getLastSeenAt(),
                s.getId().equals(currentSessionId));
    }

    private UserAccount verifyCredentials(String organizationCode, String rawUsername, String password,
                                          ClientInfo client, Instant now) {
        String username = UserAccount.normaliseUsername(rawUsername);
        Optional<Organization> organization = organizations.findByCode(organizationCode.trim().toUpperCase())
                .filter(Organization::isActive);
        Optional<UserAccount> found = organization.flatMap(o -> users.findByOrganizationIdAndUsername(o.getId(), username));

        if (found.isEmpty()) {
            passwordEncoder.matches(password, dummyHash);
            attempts.save(new LoginAttempt(organization.map(Organization::getId).orElse(null), null, username,
                    false, organization.isEmpty() ? "UNKNOWN_ORGANIZATION" : "UNKNOWN_USER",
                    client.ipAddress(), client.userAgent(), now));
            throw new UnauthorizedException("INVALID_CREDENTIALS", INVALID_MESSAGE);
        }

        UserAccount user = found.get();
        Optional<String> blocker = user.signInBlocker(now);
        if (blocker.isPresent()) {
            attempts.save(attempt(user, false, blocker.get(), client, now));
            throw blocked(blocker.get(), user, now);
        }

        if (user.getPasswordHash() == null || !passwordEncoder.matches(password, user.getPasswordHash())) {
            boolean locked = user.recordFailedAttempt(now, props.lockout().maxAttempts(), props.lockout().duration());
            attempts.save(attempt(user, false, "INVALID_PASSWORD", client, now));
            if (locked) {
                securityEvents.record("ACCOUNT_LOCKED", null, user.getOrganizationId(), null, user.getId());
                log.warn("User {} locked after repeated failed sign-in attempts", user.getId());
                throw blocked("ACCOUNT_LOCKED", user, now);
            }
            throw new UnauthorizedException("INVALID_CREDENTIALS", INVALID_MESSAGE);
        }
        return user;
    }

    private void setNewPassword(UserAccount user, String newPassword, Instant now) {
        passwordPolicy.check(newPassword, user.getUsername());
        user.changePassword(passwordEncoder.encode(newPassword), now);
    }

    private UUID chooseFacility(UserAccount user, UUID requested, Set<UUID> workable) {
        if (requested != null) {
            facilityAccess.requireWorkable(user, requested, workable);
            return requested;
        }
        return facilityAccess.defaultFacility(user, workable).orElse(null);
    }

    /**
     * Issues a token pair under the MFA policy. A user who needs an
     * authenticator and is past the grace period gets an enrolment-only pair.
     */
    private AuthDtos.TokenResponse issue(UserAccount user, AccessSession session, Set<UUID> workable,
                                         boolean mfaEnrolled, Instant now) {
        MfaPolicy.Decision decision = mfaPolicy.decide(user, mfaEnrolled, session.isMfaVerified(), now);
        if (decision.restricted()) {
            securityEvents.record("MFA_ENROLMENT_ONLY", user.getId(), user.getOrganizationId(),
                    session.getFacilityId(), user.getId());
        }
        TokenService.IssuedTokens issued = tokens.issue(user, session, workable, decision.restricted(), now);
        return new AuthDtos.TokenResponse(issued.accessToken(), "Bearer",
                Duration.between(now, issued.accessTokenExpiresAt()).toSeconds(),
                issued.accessTokenExpiresAt(), issued.refreshToken(), issued.refreshTokenExpiresAt(),
                profile(user, workable, session.getFacilityId(), session.getId(), mfaEnrolled, decision));
    }

    private static AuthDtos.UserProfile profile(UserAccount user, Set<UUID> workable, UUID facilityId,
                                                UUID sessionId, boolean mfaEnrolled, MfaPolicy.Decision mfa) {
        boolean only = mfa.restricted();
        return new AuthDtos.UserProfile(user.getId(), user.getUsername(), user.getFullName(),
                user.getOrganizationId(), facilityId, List.copyOf(workable),
                only ? List.of() : List.copyOf(user.roleCodes()),
                only ? List.of() : List.copyOf(user.permissionCodes()),
                mfaEnrolled, sessionId, only, mfa.enrolBy());
    }

    private static LoginAttempt attempt(UserAccount user, boolean ok, String reason, ClientInfo client, Instant now) {
        return new LoginAttempt(user.getOrganizationId(), user.getId(), user.getUsername(), ok, reason,
                client.ipAddress(), client.userAgent(), now);
    }

    private static DomainException blocked(String reason, UserAccount user, Instant now) {
        return switch (reason) {
            case "ACCOUNT_LOCKED" -> new DomainException("ACCOUNT_LOCKED",
                    "Too many failed attempts. Try again in "
                            + Math.max(1, Duration.between(now, user.getLockedUntil()).toMinutes())
                            + " minutes or ask an administrator to unlock the account.", HttpStatus.LOCKED);
            case "ACCOUNT_SUSPENDED" -> new DomainException("ACCOUNT_SUSPENDED",
                    "This account is suspended. Contact your administrator.", HttpStatus.FORBIDDEN);
            default -> new DomainException(reason, "This account cannot sign in. Contact your administrator.",
                    HttpStatus.FORBIDDEN);
        };
    }

    private static UnauthorizedException invalidRefresh() {
        return new UnauthorizedException("INVALID_REFRESH_TOKEN", "Your session has ended. Sign in again.");
    }
}
