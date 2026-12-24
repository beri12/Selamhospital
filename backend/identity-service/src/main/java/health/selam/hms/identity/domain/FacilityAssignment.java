package health.selam.hms.identity.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.util.Objects;
import java.util.UUID;

/** A facility the user may work in. One of them is the default at sign-in. */
@Embeddable
public class FacilityAssignment {

    @Column(name = "facility_id", nullable = false)
    private UUID facilityId;

    @Column(name = "is_primary", nullable = false)
    private boolean primary;

    protected FacilityAssignment() {}

    public FacilityAssignment(UUID facilityId, boolean primary) {
        this.facilityId = facilityId;
        this.primary = primary;
    }

    public UUID getFacilityId() { return facilityId; }
    public boolean isPrimary() { return primary; }

    @Override
    public boolean equals(Object o) {
        return o instanceof FacilityAssignment other && Objects.equals(facilityId, other.facilityId);
    }

    @Override
    public int hashCode() {
        return Objects.hashCode(facilityId);
    }
}
