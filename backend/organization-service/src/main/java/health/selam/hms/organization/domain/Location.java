package health.selam.hms.organization.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** A room, counter, bay or ward. Beds inside a ward belong to the admission service. */
@Entity
@Table(name = "locations")
public class Location extends TrackedEntity {

    @Column(name = "facility_id", nullable = false, updatable = false)
    private UUID facilityId;

    @Column(name = "department_id", nullable = false, updatable = false)
    private UUID departmentId;

    @Column(name = "code", nullable = false, length = 40, updatable = false)
    private String code;

    @Column(name = "name", nullable = false, length = 160)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(name = "location_type", nullable = false, length = 30)
    private LocationType type;

    @Column(name = "capacity")
    private Integer capacity;

    protected Location() {}

    public Location(UUID id, UUID organizationId, UUID facilityId, UUID departmentId, String code, String name,
                    LocationType type, Integer capacity, UUID actor, Instant now) {
        super(id, organizationId, actor, now);
        this.facilityId = facilityId;
        this.departmentId = departmentId;
        this.code = code;
        this.name = name;
        this.type = type;
        this.capacity = capacity;
    }

    public UUID getFacilityId() { return facilityId; }
    public UUID getDepartmentId() { return departmentId; }
    public String getCode() { return code; }
    public String getName() { return name; }
    public LocationType getType() { return type; }
    public Integer getCapacity() { return capacity; }
}
