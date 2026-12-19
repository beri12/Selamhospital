package health.selam.hms.appointment.api;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

public final class AppointmentDtos {

    private AppointmentDtos() {}

    // Directory

    public record DoctorView(UUID id, String fullName) {}

    public record DepartmentView(UUID id, String code, String name) {}

    // Schedules

    public record CreateScheduleRequest(
            @NotNull UUID doctorId,
            @NotNull UUID departmentId,
            @NotNull DayOfWeek day,
            @NotNull LocalTime startTime,
            @NotNull LocalTime endTime,
            @NotNull @Min(5) @Max(240) Integer slotMinutes,
            @Size(max = 60) String room,
            @NotNull LocalDate validFrom,
            LocalDate validTo) {}

    public record EndScheduleRequest(@NotNull LocalDate lastDay) {}

    public record ScheduleView(UUID id, UUID doctorId, String doctorName, UUID departmentId, String departmentName,
                               DayOfWeek day, LocalTime startTime, LocalTime endTime, int slotMinutes, String room,
                               LocalDate validFrom, LocalDate validTo) {}

    // Availability and booking

    public enum SlotState { FREE, BOOKED, PAST }

    public record SlotView(Instant start, Instant end, SlotState state, UUID departmentId, String room,
                           UUID appointmentId) {}

    public record DayView(LocalDate date, String timeZone, UUID doctorId, String doctorName, List<SlotView> slots) {}

    public record BookRequest(
            @NotNull UUID patientId,
            @NotNull UUID doctorId,
            @NotNull Instant start,
            @NotNull @Pattern(regexp = "CONSULTATION|FOLLOW_UP|REVIEW|PROCEDURE") String type,
            @Size(max = 500) String reason) {}

    public record RescheduleRequest(UUID doctorId, @NotNull Instant start) {}

    public record CancelRequest(@NotBlank @Size(max = 500) String reason) {}

    /** Times are instants; {@code timeZone} is the facility's, for showing them in clinic time. */
    public record AppointmentView(UUID id, UUID patientId, UUID facilityId, String facilityName, String timeZone,
                                  UUID doctorId, String doctorName, UUID departmentId,
                                  String departmentName, String room, String type, Instant start, Instant end,
                                  String status, String reason, String cancelReason, Instant checkedInAt,
                                  UUID ticketId, String ticketNumber) {}

    // Queue

    public record WalkInRequest(@NotNull UUID patientId) {}

    public record CallRequest(@Size(max = 60) String room) {}

    public record TriageRequest(@NotNull @Pattern(regexp = "RED|ORANGE|YELLOW|GREEN|BLUE") String level) {}

    public record TicketView(UUID id, String number, UUID patientId, UUID appointmentId, String triageLevel,
                             String status, Instant issuedAt, Instant calledAt, String room, Instant scheduledStart,
                             String doctorName) {}

    public record BoardView(UUID departmentId, String departmentName, LocalDate date, String timeZone,
                            List<TicketView> tickets, int servedToday) {}
}
