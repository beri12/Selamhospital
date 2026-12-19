package health.selam.hms.appointment.reference;

import java.util.List;
import java.util.UUID;

/** A staff member as the appointment service knows them, from identity's events. */
public record StaffReference(UUID userId, UUID organizationId, String fullName, List<String> roles,
                             List<UUID> facilityIds, String status) {

    /**
     * A suspended or closed account cannot be booked. A new account that has
     * not signed in yet (PENDING) or is briefly locked out can: a doctor's
     * clinic is often set up before their first day.
     */
    public boolean working() {
        return !"SUSPENDED".equals(status) && !"CLOSED".equals(status);
    }

    public boolean isDoctor() {
        return roles.contains("DOCTOR");
    }

    public boolean worksAt(UUID facilityId) {
        return facilityIds.contains(facilityId);
    }
}
