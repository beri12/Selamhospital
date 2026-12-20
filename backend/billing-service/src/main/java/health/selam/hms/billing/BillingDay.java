package health.selam.hms.billing;

import health.selam.hms.common.facility.FacilityReference;
import health.selam.hms.common.facility.FacilityReferences;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * The open facility a cashier works at, and the date there: a price is the one
 * in force on the local day of the service, and numbers run per local year.
 */
@Component
public class BillingDay {

    public record Today(FacilityReference facility, LocalDate date, Instant now) {}

    private final FacilityReferences facilities;
    private final Clock clock;

    public BillingDay(FacilityReferences facilities, Clock clock) {
        this.facilities = facilities;
        this.clock = clock;
    }

    public Today at(UUID organizationId, UUID facilityId, String refused) {
        FacilityReference f = facilities.requireOpen(organizationId, facilityId, refused);
        Instant now = now();
        return new Today(f, localDate(f, now), now);
    }

    public Instant now() {
        return Instant.now(clock).truncatedTo(ChronoUnit.MICROS);
    }

    /** The facility's local date at an instant; UTC when the facility is not known here yet. */
    public LocalDate dateAt(UUID organizationId, UUID facilityId, Instant at) {
        Optional<FacilityReference> f = facilities.find(organizationId, facilityId);
        return f.map(r -> localDate(r, at)).orElse(at.atZone(ZoneOffset.UTC).toLocalDate());
    }

    private static LocalDate localDate(FacilityReference f, Instant at) {
        ZoneId zone = f.timeZone() == null ? ZoneOffset.UTC : ZoneId.of(f.timeZone());
        return at.atZone(zone).toLocalDate();
    }
}
