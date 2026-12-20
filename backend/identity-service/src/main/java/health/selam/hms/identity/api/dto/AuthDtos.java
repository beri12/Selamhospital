package health.selam.hms.identity.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class AuthDtos {

    private AuthDtos() {}

    public record LoginRequest(
            @NotBlank @Size(max = 40) String organizationCode,
            @NotBlank @Size(max = 160) String username,
            @NotBlank @Size(max = 128) String password,
            @Pattern(regexp = "\\d{6}", message = "The code has six digits") String totpCode,
            UUID facilityId,
            @Size(max = 120) String deviceId) {

        @Override
        public String toString() {
            return "LoginRequest[organizationCode=" + organizationCode + ", username=" + username + "]";
        }
    }

    public record RefreshRequest(@NotBlank @Size(max = 200) String refreshToken) {

        @Override
        public String toString() {
            return "RefreshRequest[redacted]";
        }
    }

    public record TokenResponse(
            String accessToken,
            String tokenType,
            long expiresIn,
            Instant accessTokenExpiresAt,
            String refreshToken,
            Instant refreshTokenExpiresAt,
            UserProfile user) {}

    public record UserProfile(
            UUID userId,
            String username,
            String fullName,
            UUID organizationId,
            UUID facilityId,
            List<UUID> allowedFacilities,
            List<String> roles,
            List<String> permissions,
            boolean mfaEnrolled,
            UUID sessionId,
            /** Only an authenticator can be set up until one is used; nothing else is allowed. */
            boolean mfaEnrolmentOnly,
            /** Set while the user still may sign in without one: the end of the grace period. */
            Instant mfaEnrolBy) {}

    public record ChangePasswordRequest(
            @NotBlank @Size(max = 128) String currentPassword,
            @NotBlank @Size(max = 128) String newPassword) {

        @Override
        public String toString() {
            return "ChangePasswordRequest[redacted]";
        }
    }

    /** Used when sign-in was refused with PASSWORD_CHANGE_REQUIRED. No token is held yet. */
    public record ExpiredPasswordChangeRequest(
            @NotBlank @Size(max = 40) String organizationCode,
            @NotBlank @Size(max = 160) String username,
            @NotBlank @Size(max = 128) String currentPassword,
            @NotBlank @Size(max = 128) String newPassword) {

        @Override
        public String toString() {
            return "ExpiredPasswordChangeRequest[organizationCode=" + organizationCode + ", username=" + username + "]";
        }
    }

    /** Moves the current session to another facility the user is assigned to. */
    public record SwitchFacilityRequest(@NotNull UUID facilityId) {}

    public record TotpEnrollmentResponse(String secret, String otpauthUri) {}

    public record TotpCodeRequest(@NotBlank @Pattern(regexp = "\\d{6}", message = "The code has six digits") String code) {}

    public record SessionView(
            UUID sessionId,
            UUID facilityId,
            String deviceId,
            String ipAddress,
            String userAgent,
            boolean mfaVerified,
            Instant startedAt,
            Instant lastSeenAt,
            boolean current) {}
}
