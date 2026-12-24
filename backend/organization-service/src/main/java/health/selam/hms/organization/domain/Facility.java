package health.selam.hms.organization.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * A hospital, or a branch, clinic, specialty centre, laboratory or pharmacy.
 * A hospital is always at the top of its tree; the others may sit under one.
 * The identifier is the facility_id that tokens and every other service carry.
 */
@Entity
@Table(name = "facilities")
public class Facility extends TrackedEntity {

    @Column(name = "parent_id", updatable = false)
    private UUID parentId;

    @Column(name = "code", nullable = false, length = 40, updatable = false)
    private String code;

    @Column(name = "name", nullable = false, length = 160)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(name = "facility_type", nullable = false, length = 30, updatable = false)
    private FacilityType type;

    @Column(name = "region", length = 80)
    private String region;

    @Column(name = "city", length = 80)
    private String city;

    @Column(name = "sub_city", length = 80)
    private String subCity;

    @Column(name = "woreda", length = 40)
    private String woreda;

    @Column(name = "address_line", length = 200)
    private String addressLine;

    @Column(name = "phone", length = 40)
    private String phone;

    @Column(name = "email", length = 160)
    private String email;

    @Column(name = "licence_number", length = 80)
    private String licenceNumber;

    @Column(name = "time_zone", nullable = false, length = 60)
    private String timeZone;

    protected Facility() {}

    public Facility(UUID id, UUID organizationId, UUID parentId, String code, String name, FacilityType type,
                    String timeZone, UUID actor, Instant now) {
        super(id, organizationId, actor, now);
        if (type == FacilityType.HOSPITAL && parentId != null) {
            throw new IllegalArgumentException("A hospital cannot sit under another facility");
        }
        this.parentId = parentId;
        this.code = code;
        this.name = name;
        this.type = type;
        this.timeZone = timeZone;
    }

    public void describe(String name, String region, String city, String subCity, String woreda, String addressLine,
                         String phone, String email, String licenceNumber, String timeZone, UUID actor, Instant now) {
        this.name = name;
        this.region = region;
        this.city = city;
        this.subCity = subCity;
        this.woreda = woreda;
        this.addressLine = addressLine;
        this.phone = phone;
        this.email = email;
        this.licenceNumber = licenceNumber;
        this.timeZone = timeZone;
        touch(actor, now);
    }

    public UUID getParentId() { return parentId; }
    public String getCode() { return code; }
    public String getName() { return name; }
    public FacilityType getType() { return type; }
    public String getRegion() { return region; }
    public String getCity() { return city; }
    public String getSubCity() { return subCity; }
    public String getWoreda() { return woreda; }
    public String getAddressLine() { return addressLine; }
    public String getPhone() { return phone; }
    public String getEmail() { return email; }
    public String getLicenceNumber() { return licenceNumber; }
    public String getTimeZone() { return timeZone; }
}
