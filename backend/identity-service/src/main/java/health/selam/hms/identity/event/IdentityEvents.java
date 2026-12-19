package health.selam.hms.identity.event;

import java.util.List;
import java.util.UUID;

/** Events carry identifiers and the minimum a consumer needs. Never a password, hash or token. */
public final class IdentityEvents {

    public static final String AGGREGATE = "user";

    private IdentityEvents() {}

    public record UserCreated(UUID userId, UUID organizationId, String username, List<String> roles,
                              List<UUID> facilityIds) {}

    public record UserStatusChanged(UUID userId, UUID organizationId, String status, String reason) {}

    public record UserAccessChanged(UUID userId, UUID organizationId, List<String> roles, List<UUID> facilityIds) {}
}
