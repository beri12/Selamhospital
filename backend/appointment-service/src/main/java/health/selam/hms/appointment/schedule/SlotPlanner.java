package health.selam.hms.appointment.schedule;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Cuts a day's sessions into slots. A session from 08:30 to 12:00 in 20 minute
 * slots has ten slots, the last from 11:30 to 11:50: a slot that would run past
 * the end of the session is not offered.
 */
public final class SlotPlanner {

    public record PlannedSlot(UUID scheduleId, UUID departmentId, String room, Instant start, Instant end) {}

    private SlotPlanner() {}

    public static List<PlannedSlot> slots(List<Schedule> schedules, LocalDate date, ZoneId zone) {
        List<PlannedSlot> out = new ArrayList<>();
        for (Schedule s : schedules) {
            if (!s.runsOn(date)) {
                continue;
            }
            // End is after start (the table checks it), so a session never crosses midnight.
            int from = s.start().toSecondOfDay() / 60;
            int to = s.end().toSecondOfDay() / 60;
            for (int m = from; m + s.slotMinutes() <= to; m += s.slotMinutes()) {
                Instant start = LocalDateTime.of(date, LocalTime.ofSecondOfDay(m * 60L)).atZone(zone).toInstant();
                out.add(new PlannedSlot(s.id(), s.departmentId(), s.room(), start,
                        start.plusSeconds(60L * s.slotMinutes())));
            }
        }
        out.sort(Comparator.comparing(PlannedSlot::start));
        return out;
    }

    /** The slot that starts exactly at {@code start}, if the schedules offer one. */
    public static Optional<PlannedSlot> slotAt(List<Schedule> schedules, Instant start, ZoneId zone) {
        LocalDate date = start.atZone(zone).toLocalDate();
        return slots(schedules, date, zone).stream().filter(p -> p.start().equals(start)).findFirst();
    }

    /** Two sessions clash if they share a weekday, their hours overlap and their dates of validity overlap. */
    public static boolean clash(Schedule a, Schedule b) {
        if (a.day() != b.day()) {
            return false;
        }
        boolean hours = a.start().isBefore(b.end()) && b.start().isBefore(a.end());
        boolean dates = (a.validTo() == null || !a.validTo().isBefore(b.validFrom()))
                && (b.validTo() == null || !b.validTo().isBefore(a.validFrom()));
        return hours && dates;
    }
}
