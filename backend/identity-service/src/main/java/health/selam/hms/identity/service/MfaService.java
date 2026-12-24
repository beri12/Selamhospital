package health.selam.hms.identity.service;

import health.selam.hms.common.error.ConflictException;
import health.selam.hms.common.error.NotFoundException;
import health.selam.hms.common.error.UnauthorizedException;
import health.selam.hms.identity.api.dto.AuthDtos;
import health.selam.hms.identity.domain.AccessSession;
import health.selam.hms.identity.domain.MfaMethod;
import health.selam.hms.identity.domain.Organization;
import health.selam.hms.identity.domain.UserAccount;
import health.selam.hms.identity.repository.IdentityRepositories.MfaRepository;
import health.selam.hms.identity.repository.IdentityRepositories.OrganizationRepository;
import health.selam.hms.identity.repository.IdentityRepositories.UserRepository;
import health.selam.hms.identity.security.SecretCipher;
import health.selam.hms.identity.security.Totp;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.OptionalLong;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * TOTP enrolment. A secret becomes active only after the user proves the app
 * produces the right code, so a mistyped enrolment cannot lock anyone out.
 * Removing a confirmed factor needs a current code.
 */
@Service
public class MfaService {

    private final MfaRepository mfa;
    private final UserRepository users;
    private final OrganizationRepository organizations;
    private final SecretCipher cipher;
    private final SecurityEvents securityEvents;
    private final health.selam.hms.identity.repository.IdentityRepositories.SessionRepository sessions;
    private final SecureRandom random = new SecureRandom();

    public MfaService(MfaRepository mfa, UserRepository users, OrganizationRepository organizations,
                      SecretCipher cipher, SecurityEvents securityEvents,
                      health.selam.hms.identity.repository.IdentityRepositories.SessionRepository sessions) {
        this.sessions = sessions;
        this.mfa = mfa;
        this.users = users;
        this.organizations = organizations;
        this.cipher = cipher;
        this.securityEvents = securityEvents;
    }

    @Transactional
    public AuthDtos.TotpEnrollmentResponse startTotpEnrollment(UUID userId, UUID organizationId) {
        Instant now = Instant.now();
        UserAccount user = users.findByIdAndOrganizationId(userId, organizationId)
                .orElseThrow(() -> new NotFoundException("USER_NOT_FOUND", "No such user."));
        MfaMethod existing = mfa.findByUserIdAndMethodType(userId, MfaMethod.TOTP).orElse(null);
        if (existing != null && existing.isConfirmed()) {
            throw new ConflictException("MFA_ALREADY_ENROLLED",
                    "An authenticator is already set up. Remove it first to set up a new one.");
        }
        String secret = Totp.newSecret(random);
        if (existing == null) {
            mfa.save(new MfaMethod(UUID.randomUUID(), userId, MfaMethod.TOTP, cipher.encrypt(secret), now));
        } else {
            existing.replaceSecret(cipher.encrypt(secret), now);
        }
        String issuer = "Selam HMS " + organizations.findById(organizationId).map(Organization::getCode).orElse("");
        return new AuthDtos.TotpEnrollmentResponse(secret, Totp.otpAuthUri(issuer.trim(), user.getUsername(), secret));
    }

    @Transactional
    public void confirmTotp(UUID userId, UUID organizationId, UUID sessionId, String code) {
        Instant now = Instant.now();
        MfaMethod method = mfa.findByUserIdAndMethodType(userId, MfaMethod.TOTP)
                .orElseThrow(() -> new NotFoundException("MFA_NOT_STARTED", "Start the authenticator set-up first."));
        if (method.isConfirmed()) {
            throw new ConflictException("MFA_ALREADY_ENROLLED", "The authenticator is already confirmed.");
        }
        OptionalLong step = Totp.verify(cipher.decrypt(method.getEncryptedSecret()), code, now);
        if (step.isEmpty()) {
            throw new UnauthorizedException("MFA_INVALID", "That code is not correct. Check the time on the phone.");
        }
        method.confirm(step.getAsLong(), now);
        // The code was proved in this session, so its next refresh carries the
        // user's full access. Other sessions must sign in again with a code.
        sessions.findByIdAndUserId(sessionId, userId).ifPresent(AccessSession::markMfaVerified);
        securityEvents.record("MFA_ENROLLED", userId, organizationId, null, userId);
    }

    @Transactional
    public void removeTotp(UUID userId, UUID organizationId, String code) {
        MfaMethod method = mfa.findByUserIdAndMethodType(userId, MfaMethod.TOTP)
                .filter(MfaMethod::isConfirmed)
                .orElseThrow(() -> new NotFoundException("MFA_NOT_ENROLLED", "No authenticator is set up."));
        OptionalLong step = Totp.verify(cipher.decrypt(method.getEncryptedSecret()), code, Instant.now());
        if (step.isEmpty() || !method.acceptStep(step.getAsLong())) {
            throw new UnauthorizedException("MFA_INVALID", "That code is not correct or has already been used.");
        }
        mfa.delete(method);
        securityEvents.record("MFA_REMOVED", userId, organizationId, null, userId);
    }

    /** An administrator removes a lost authenticator so the user can enrol again. */
    @Transactional
    public void resetForUser(UUID userId) {
        mfa.findByUserIdAndMethodType(userId, MfaMethod.TOTP).ifPresent(mfa::delete);
    }
}
