package health.selam.hms.appointment.schedule;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.UUID;

/** One weekly clinic session of one doctor, in the facility's local time. */
public record Schedule(UUID id, UUID organizationId, UUID facilityId, UUID doctorId, UUID departmentId,
                       DayOfWeek day, LocalTime start, LocalTime end, int slotMinutes, String room,
                       LocalDate validFrom, LocalDate validTo) {

    public boolean runsOn(LocalDate date) {
        return date.getDayOfWeek() == day && !date.isBefore(validFrom) && (validTo == null || !date.isAfter(validTo));
    }
}
