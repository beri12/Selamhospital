package health.selam.hms.appointment.booking;

import java.time.Instant;
import java.util.UUID;

public record Appointment(UUID id, UUID organizationId, UUID facilityId, UUID patientId, UUID doctorId,
                          UUID departmentId, UUID slotId, UUID scheduleId, String type, Instant start, Instant end,
                          String status, String reason, String cancelReason, String room, Instant checkedInAt,
                          UUID ticketId, String ticketNumber) {

    public static final String BOOKED = "BOOKED";
    public static final String CHECKED_IN = "CHECKED_IN";
    public static final String IN_CONSULTATION = "IN_CONSULTATION";
    public static final String COMPLETED = "COMPLETED";
    public static final String CANCELLED = "CANCELLED";
    public static final String DID_NOT_ATTEND = "DID_NOT_ATTEND";
}
