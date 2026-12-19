package health.selam.hms.organization.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** Something the organisation charges for. Its price is held in approved tariffs. */
@Entity
@Table(name = "billable_services")
public class BillableService extends TrackedEntity {

    @Column(name = "code", nullable = false, length = 40, updatable = false)
    private String code;

    @Column(name = "name", nullable = false, length = 200)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(name = "category", nullable = false, length = 30)
    private ServiceCategory category;

    protected BillableService() {}

    public BillableService(UUID id, UUID organizationId, String code, String name, ServiceCategory category,
                           UUID actor, Instant now) {
        super(id, organizationId, actor, now);
        this.code = code;
        this.name = name;
        this.category = category;
    }

    public void rename(String name, ServiceCategory category, UUID actor, Instant now) {
        this.name = name;
        this.category = category;
        touch(actor, now);
    }

    public String getCode() { return code; }
    public String getName() { return name; }
    public ServiceCategory getCategory() { return category; }
}
