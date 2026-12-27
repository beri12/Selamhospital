package health.selam.hms.notification.staff;

import java.util.List;
import java.util.UUID;

/** A member of staff as this service knows them, from identity's events. */
public record Colleague(UUID userId, String fullName, List<String> roles, List<UUID> facilityIds, String status) {

    /** A new account that has not signed in yet, or is briefly locked out, can still be written to. */
    public boolean working() {
        return !"SUSPENDED".equals(status) && !"CLOSED".equals(status);
    }
}
