package health.selam.hms.appointment;

import static org.assertj.core.api.Assertions.assertThat;

import health.selam.hms.appointment.schedule.Schedule;
import health.selam.hms.appointment.schedule.SlotPlanner;
import health.selam.hms.appointment.schedule.SlotPlanner.PlannedSlot;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SlotPlannerTest {

    static final ZoneId ADDIS = ZoneId.of("Africa/Addis_Ababa");
    static final LocalDate MONDAY = LocalDate.of(2027, 1, 4);

    static Schedule session(DayOfWeek day, String from, String to, int minutes, LocalDate validFrom, LocalDate validTo) {
        return new Schedule(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), day, LocalTime.parse(from), LocalTime.parse(to), minutes, null, validFrom, validTo);
    }

    @Test
    @DisplayName("A slot that would run past the end of the session is not offered")
    void lastSlotFitsInsideTheSession() {
        List<PlannedSlot> slots = SlotPlanner.slots(List.of(session(DayOfWeek.MONDAY, "08:30", "12:00", 20, MONDAY,
                null)), MONDAY, ADDIS);
        assertThat(slots).hasSize(10);
        assertThat(slots.get(0).start()).isEqualTo(Instant.parse("2027-01-04T05:30:00Z"));
        assertThat(slots.get(9).end()).isEqualTo(Instant.parse("2027-01-04T08:50:00Z")); // 11:50 local
    }

    @Test
    @DisplayName("Sessions run only on their weekday and inside their dates; two sessions merge in time order")
    void datesAndOrder() {
        Schedule afternoon = session(DayOfWeek.MONDAY, "14:00", "15:00", 30, MONDAY, MONDAY.plusDays(7));
        Schedule morning = session(DayOfWeek.MONDAY, "09:00", "10:00", 30, MONDAY, null);
        assertThat(SlotPlanner.slots(List.of(afternoon, morning), MONDAY, ADDIS))
                .extracting(PlannedSlot::scheduleId)
                .containsExactly(morning.id(), morning.id(), afternoon.id(), afternoon.id());
        assertThat(SlotPlanner.slots(List.of(afternoon), MONDAY.plusDays(14), ADDIS)).as("after its last day").isEmpty();
        assertThat(SlotPlanner.slots(List.of(afternoon), MONDAY.minusDays(7), ADDIS)).as("before its first").isEmpty();
        assertThat(SlotPlanner.slots(List.of(morning), MONDAY.plusDays(1), ADDIS)).as("Tuesday").isEmpty();
    }

    @Test
    @DisplayName("Only an exact slot start is a slot")
    void slotAt() {
        List<Schedule> s = List.of(session(DayOfWeek.MONDAY, "09:00", "10:00", 15, MONDAY, null));
        assertThat(SlotPlanner.slotAt(s, Instant.parse("2027-01-04T06:15:00Z"), ADDIS)).isPresent();
        assertThat(SlotPlanner.slotAt(s, Instant.parse("2027-01-04T06:10:00Z"), ADDIS)).isEmpty();
        assertThat(SlotPlanner.slotAt(s, Instant.parse("2027-01-04T07:00:00Z"), ADDIS)).as("the session's end").isEmpty();
    }

    @Test
    @DisplayName("Sessions clash when weekday, hours and dates all overlap; back to back does not")
    void clash() {
        Schedule a = session(DayOfWeek.MONDAY, "09:00", "12:00", 20, MONDAY, null);
        assertThat(SlotPlanner.clash(a, session(DayOfWeek.MONDAY, "11:00", "13:00", 20, MONDAY, null))).isTrue();
        assertThat(SlotPlanner.clash(a, session(DayOfWeek.MONDAY, "12:00", "13:00", 20, MONDAY, null))).isFalse();
        assertThat(SlotPlanner.clash(a, session(DayOfWeek.TUESDAY, "09:00", "12:00", 20, MONDAY, null))).isFalse();
        Schedule ended = session(DayOfWeek.MONDAY, "09:00", "12:00", 20, MONDAY.minusDays(30), MONDAY.minusDays(1));
        assertThat(SlotPlanner.clash(a, ended)).as("one ended before the other starts").isFalse();
        assertThat(SlotPlanner.clash(session(DayOfWeek.MONDAY, "09:00", "12:00", 20, MONDAY.plusDays(30), null), a))
                .as("open-ended overlaps a later start").isTrue();
    }
}
