package health.selam.hms.identity.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Identity settings. Secrets (the signing key, the data key, the bootstrap
 * password) come from the environment or a secret store, never from a file in
 * the repository.
 */
@ConfigurationProperties(prefix = "selam.identity")
public record IdentityProperties(
        @DefaultValue("http://localhost:8081") String issuer,
        @DefaultValue("15m") Duration accessTokenTtl,
        @DefaultValue("12h") Duration refreshTokenTtl,
        @DefaultValue Lockout lockout,
        @DefaultValue Keys keys,
        @DefaultValue Mfa mfa,
        @DefaultValue Bootstrap bootstrap) {

    public record Lockout(
            @DefaultValue("5") int maxAttempts,
            @DefaultValue("15m") Duration duration) {}

    /**
     * Who must use an authenticator. requiredRoles: users holding any of these
     * roles; customRolesRequire: also users holding a role the organisation
     * created itself, since its permissions are not known in advance.
     * gracePeriod: how long such a user may still sign in with a password
     * alone, counted from the first sign-in that found them without one. After
     * it, a password alone gives a token that can only enrol an authenticator.
     */
    public record Mfa(
            @DefaultValue({"SUPER_ADMIN", "ORG_ADMIN", "HOSPITAL_ADMIN", "BRANCH_ADMIN", "DOCTOR", "NURSE",
                    "PHARMACIST", "LAB_TECHNICIAN", "PATHOLOGIST", "RADIOLOGIST", "RADIOGRAPHER", "MEDICAL_RECORDS",
                    "MEDICAL_DIRECTOR", "CASHIER", "ACCOUNTANT", "INSURANCE_OFFICER", "AUDITOR"})
            java.util.Set<String> requiredRoles,
            @DefaultValue("true") boolean customRolesRequire,
            @DefaultValue("7d") Duration gracePeriod) {}

    /**
     * signingKeyPem: an RSA private key in PKCS#8 PEM, at least 2048 bits.
     * dataKey: 32 random bytes, base64, used to encrypt MFA secrets at rest.
     * allowEphemeral: generate throwaway keys at start-up. For local
     * development and tests only; tokens and MFA enrolments do not survive a
     * restart, and the service refuses to start without keys when it is false.
     */
    public record Keys(
            String signingKeyPem,
            @DefaultValue("selam-identity-1") String signingKeyId,
            String dataKey,
            @DefaultValue("false") boolean allowEphemeral) {}

    /**
     * Creates the first organisation and its administrator on an empty
     * database. Nothing is created unless all four values are provided, and the
     * administrator must change the password at first sign-in.
     */
    public record Bootstrap(
            String organizationCode,
            String organizationName,
            String adminUsername,
            String adminPassword,
            @DefaultValue("Platform administrator") String adminFullName) {

        public boolean configured() {
            return notBlank(organizationCode) && notBlank(organizationName)
                    && notBlank(adminUsername) && notBlank(adminPassword);
        }

        private static boolean notBlank(String s) {
            return s != null && !s.isBlank();
        }
    }
}
