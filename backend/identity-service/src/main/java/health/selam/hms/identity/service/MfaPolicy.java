package health.selam.hms.identity.service;

import health.selam.hms.identity.config.IdentityProperties;
import health.selam.hms.identity.domain.SystemRole;
import health.selam.hms.identity.domain.UserAccount;
import java.time.Instant;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * Decides whether a sign-in must have used an authenticator.
 *
 * Clinical, financial and administrative roles need one (docs/security.md).
 * A user who needs one and has none may keep signing in with a password for
 * the grace period, so nobody is locked out the day the rule starts. After it,
 * a password alone gives a token that can do nothing but enrol.
 */
@Component
public class MfaPolicy {

    /** What a session is allowed: everything, or only to set up an authenticator. */
    public record Decision(boolean restricted, Instant enrolBy) {
        static final Decision NOT_REQUIRED = new Decision(false, null);
    }

    private static final Set<String> SYSTEM_ROLES =
            Arrays.stream(SystemRole.values()).map(Enum::name).collect(Collectors.toUnmodifiableSet());

    private final IdentityProperties.Mfa props;

    public MfaPolicy(IdentityProperties props) {
        this.props = props.mfa();
    }

    public boolean required(UserAccount user) {
        return user.roleCodes().stream().anyMatch(code -> props.requiredRoles().contains(code)
                || (props.customRolesRequire() && !SYSTEM_ROLES.contains(code)));
    }

    /**
     * @param enrolled         the user has a confirmed authenticator
     * @param sessionVerified  this session presented a code
     */
    public Decision decide(UserAccount user, boolean enrolled, boolean sessionVerified, Instant now) {
        if (sessionVerified || !required(user)) {
            return Decision.NOT_REQUIRED;
        }
        // Needed and not used in this session. An enrolled user is always asked
        // for a code at sign-in, so this is a session from before enrolment.
        Instant enrolBy = user.mfaRequiredSince(now).plus(props.gracePeriod());
        boolean restricted = !now.isBefore(enrolBy);
        return new Decision(restricted, enrolled ? null : enrolBy);
    }
}
