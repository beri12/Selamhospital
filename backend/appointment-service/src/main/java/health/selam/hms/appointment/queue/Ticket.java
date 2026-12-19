package health.selam.hms.appointment.queue;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

public record Ticket(UUID id, UUID queueId, UUID facilityId, UUID departmentId, LocalDate queueDate, UUID patientId,
                     UUID appointmentId, String number, String triageLevel, String status, Instant issuedAt,
                     Instant calledAt, String room) {

    public static final String WAITING = "WAITING";
    public static final String CALLED = "CALLED";
    public static final String IN_ROOM = "IN_ROOM";
    public static final String SERVED = "SERVED";
    public static final String ABANDONED = "ABANDONED";
}
