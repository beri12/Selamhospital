package health.selam.hms.organization.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** The organisation's legal and operating details. The organisation itself is created by identity. */
@Entity
@Table(name = "organization_profiles")
public class OrganizationProfile {

    @Id
    @Column(name = "organization_id")
    private UUID organizationId;

    @Column(name = "legal_name", nullable = false, length = 200)
    private String legalName;

    @Column(name = "display_name", nullable = false, length = 160)
    private String displayName;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "country_code", nullable = false, length = 2, columnDefinition = "char(2)")
    private String countryCode;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "default_currency", nullable = false, length = 3, columnDefinition = "char(3)")
    private String defaultCurrency;

    @Column(name = "time_zone", nullable = false, length = 60)
    private String timeZone;

    @Column(name = "tax_identifier", length = 60)
    private String taxIdentifier;

    @Column(name = "phone", length = 40)
    private String phone;

    @Column(name = "email", length = 160)
    private String email;

    @Column(name = "address", length = 400)
    private String address;

    @Version
    private long version;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "updated_by", nullable = false)
    private UUID updatedBy;

    protected OrganizationProfile() {}

    public OrganizationProfile(UUID organizationId) {
        this.organizationId = organizationId;
    }

    public void update(String legalName, String displayName, String countryCode, String defaultCurrency,
                       String timeZone, String taxIdentifier, String phone, String email, String address,
                       UUID actor, Instant now) {
        this.legalName = legalName;
        this.displayName = displayName;
        this.countryCode = countryCode;
        this.defaultCurrency = defaultCurrency;
        this.timeZone = timeZone;
        this.taxIdentifier = taxIdentifier;
        this.phone = phone;
        this.email = email;
        this.address = address;
        this.updatedBy = actor;
        this.updatedAt = now;
    }

    public UUID getOrganizationId() { return organizationId; }
    public String getLegalName() { return legalName; }
    public String getDisplayName() { return displayName; }
    public String getCountryCode() { return countryCode; }
    public String getDefaultCurrency() { return defaultCurrency; }
    public String getTimeZone() { return timeZone; }
    public String getTaxIdentifier() { return taxIdentifier; }
    public String getPhone() { return phone; }
    public String getEmail() { return email; }
    public String getAddress() { return address; }
    public long getVersion() { return version; }
    public Instant getUpdatedAt() { return updatedAt; }
}
