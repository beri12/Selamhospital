package health.selam.hms.identity.api.dto;

import health.selam.hms.identity.domain.Permission;
import health.selam.hms.identity.domain.Role;
import health.selam.hms.identity.domain.UserAccount;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public final class UserDtos {

    private UserDtos() {}

    public record CreateUserRequest(
            @NotBlank @Size(min = 3, max = 160)
            @Pattern(regexp = "[A-Za-z0-9._@-]+", message = "Letters, digits, dot, underscore, hyphen or @")
            String username,
            @NotBlank @Size(max = 200) String fullName,
            @Email @Size(max = 255) String email,
            @Size(max = 30) String phone,
            @NotNull @Size(min = 1, message = "Give the user at least one role") Set<String> roles,
            Set<UUID> facilityIds,
            UUID primaryFacilityId) {}

    public record UpdateUserRequest(
            @NotBlank @Size(max = 200) String fullName,
            @Email @Size(max = 255) String email,
            @Size(max = 30) String phone) {}

    public record ReplaceRolesRequest(@NotNull @Size(min = 1) Set<String> roles) {}

    public record ReplaceFacilitiesRequest(@NotNull Set<UUID> facilityIds, UUID primaryFacilityId) {}

    public record ReasonRequest(@NotBlank @Size(max = 500) String reason) {}

    /** The temporary password is shown once, to the administrator who created or reset it. */
    public record CreatedUserResponse(UserView user, String temporaryPassword) {}

    public record UserView(
            UUID id,
            String username,
            String fullName,
            String email,
            String phone,
            String status,
            boolean locked,
            boolean mustChangePassword,
            List<String> roles,
            List<UUID> facilityIds,
            UUID primaryFacilityId,
            Instant lastLoginAt,
            Instant createdAt) {

        public static UserView from(UserAccount u, Instant now) {
            return new UserView(u.getId(), u.getUsername(), u.getFullName(), u.getEmail(), u.getPhone(),
                    u.getStatus().name(), u.getLockedUntil() != null && u.getLockedUntil().isAfter(now),
                    u.isMustChangePassword(), List.copyOf(u.roleCodes()), List.copyOf(u.facilityIds()),
                    u.primaryFacility().orElse(null), u.getLastLoginAt(), u.getCreatedAt());
        }
    }

    public record LoginAttemptView(Instant attemptedAt, boolean successful, String failureReason,
                                   String ipAddress, String userAgent) {}

    public record RoleView(String code, String name, boolean clinical, List<String> permissions) {

        public static RoleView from(Role r) {
            return new RoleView(r.getCode(), r.getName(), r.isClinical(),
                    r.getPermissions().stream().map(Permission::getCode).sorted().toList());
        }
    }

    public record PermissionView(String code, String description) {}

    public record ReplacePermissionsRequest(@NotNull Set<String> permissions) {}
}
