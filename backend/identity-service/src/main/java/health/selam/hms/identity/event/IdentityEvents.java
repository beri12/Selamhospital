package health.selam.hms.identity.event;

import java.util.List;
import java.util.UUID;

/** Events carry identifiers and the minimum a consumer needs. Never a password, hash or token. */
public final class IdentityEvents {

    public static final String AGGREGATE = "user";

    /** Published to the compacted selam.staff topic, keyed by user. */
    public static final String STAFF = "staff";

    private IdentityEvents() {}

    public record UserCreated(UUID userId, UUID organizationId, String username, List<String> roles,
                              List<UUID> facilityIds) {}

    public record UserStatusChanged(UUID userId, UUID organizationId, String status, String reason) {}

    /**
     * A staff member's whole directory entry: who they are, what roles they
     * hold, where they work and whether their account is active. Sent on every
     * change, so the latest event is enough on its own; the appointment
     * service builds its list of doctors from it. No contact details.
     */
    public record StaffChanged(UUID userId, UUID organizationId, String fullName, List<String> roles,
                               List<UUID> facilityIds, String status) {}

    public record UserAccessChanged(UUID userId, UUID organizationId, List<String> roles, List<UUID> facilityIds) {}
}
