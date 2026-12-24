package health.selam.hms.organization.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "departments")
public class Department extends TrackedEntity {

    @Column(name = "facility_id", nullable = false, updatable = false)
    private UUID facilityId;

    @Column(name = "code", nullable = false, length = 40, updatable = false)
    private String code;

    @Column(name = "name", nullable = false, length = 160)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(name = "department_type", nullable = false, length = 30)
    private DepartmentType type;

    protected Department() {}

    public Department(UUID id, UUID organizationId, UUID facilityId, String code, String name, DepartmentType type,
                      UUID actor, Instant now) {
        super(id, organizationId, actor, now);
        this.facilityId = facilityId;
        this.code = code;
        this.name = name;
        this.type = type;
    }

    public void rename(String name, DepartmentType type, UUID actor, Instant now) {
        this.name = name;
        this.type = type;
        touch(actor, now);
    }

    public UUID getFacilityId() { return facilityId; }
    public String getCode() { return code; }
    public String getName() { return name; }
    public DepartmentType getType() { return type; }
}
