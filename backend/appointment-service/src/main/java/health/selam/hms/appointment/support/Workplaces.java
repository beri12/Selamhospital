package health.selam.hms.appointment.support;

import health.selam.hms.common.error.AccessDeniedDomainException;
import health.selam.hms.common.error.ConflictException;
import health.selam.hms.common.facility.FacilityReference;
import health.selam.hms.common.facility.FacilityReferences;
import health.selam.hms.common.tenant.TenantContext;
import java.time.ZoneId;
import org.springframework.stereotype.Component;

/**
 * Every appointment and queue action happens at the facility in the user's
 * token. It must be one they may work at, known to this service and open, and
 * its time zone must be known, because clinic times are local times.
 */
@Component
public class Workplaces {

    private final FacilityReferences facilities;

    public Workplaces(FacilityReferences facilities) {
        this.facilities = facilities;
    }

    /** For reading: the facility may have closed since; its history stays readable. */
    public Workplace current() {
        TenantContext.Principal p = TenantContext.require();
        if (p.facilityId() == null) {
            throw new ConflictException("NO_FACILITY_SELECTED", "Choose the facility you are working at first.");
        }
        if (!TenantContext.canAccessFacility(p.facilityId())) {
            throw new AccessDeniedDomainException("You are not assigned to that facility.");
        }
        FacilityReference f = facilities.find(p.organizationId(), p.facilityId()).orElseThrow(() ->
                new ConflictException("FACILITY_NOT_KNOWN", "Appointments do not know this facility yet. If it was "
                        + "set up in the last few minutes, try again shortly."));
        return of(p, f);
    }

    /** For changes: the facility must also be open. */
    public Workplace open(String refused) {
        TenantContext.Principal p = TenantContext.require();
        current();
        return of(p, facilities.requireOpen(p.organizationId(), p.facilityId(), refused));
    }

    private static Workplace of(TenantContext.Principal p, FacilityReference f) {
        if (f.timeZone() == null) {
            throw new ConflictException("FACILITY_TIME_ZONE_UNKNOWN", "The time zone of " + f.name()
                    + " has not reached appointments yet. Ask an administrator to save the facility again.");
        }
        return new Workplace(p.organizationId(), f.facilityId(), f.name(), ZoneId.of(f.timeZone()), p.userId());
    }
}
