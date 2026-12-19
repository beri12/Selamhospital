package health.selam.hms.pharmacy;

import health.selam.hms.common.facility.FacilityReference;
import health.selam.hms.common.facility.FacilityReferences;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * The open facility a pharmacist is working at, and today's date there:
 * whether a batch has expired is a question of the local calendar.
 */
@Component
public class PharmacyDay {

    public record Today(FacilityReference facility, LocalDate date, Instant now) {}

    private final FacilityReferences facilities;
    private final Clock clock;

    public PharmacyDay(FacilityReferences facilities, Clock clock) {
        this.facilities = facilities;
        this.clock = clock;
    }

    public Today at(UUID organizationId, UUID facilityId, String refused) {
        FacilityReference f = facilities.requireOpen(organizationId, facilityId, refused);
        ZoneId zone = f.timeZone() == null ? ZoneOffset.UTC : ZoneId.of(f.timeZone());
        Instant now = Instant.now(clock).truncatedTo(ChronoUnit.MICROS);
        return new Today(f, now.atZone(zone).toLocalDate(), now);
    }
}
