package health.selam.hms.patient;

import health.selam.hms.common.facility.FacilityReference;
import health.selam.hms.common.facility.FacilityReferences;
import java.time.Instant;
import java.util.UUID;

/**
 * Facilities for tests that run without a broker. In a running system these
 * rows come from the organisation service's facility events
 * ({@link FacilityEventsIT} covers that path).
 */
final class TestFacilities {

    private static final Instant LONG_AGO = Instant.parse("2026-01-01T00:00:00Z");

    private TestFacilities() {}

    static void open(FacilityReferences references, UUID org, UUID facility, String code) {
        references.apply(new FacilityReference(facility, org, null, code, code + " hospital", "HOSPITAL", "ACTIVE",
                "Africa/Addis_Ababa"),
                LONG_AGO);
    }
}
