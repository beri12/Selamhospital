package health.selam.hms.identity.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** The identity service's reference copy of an organisation, enough to resolve a sign-in. */
@Entity
@Table(name = "organizations_ref")
public class Organization {

    @Id
    private UUID id;

    @Column(name = "code", nullable = false, length = 40)
    private String code;

    @Column(name = "name", nullable = false, length = 200)
    private String name;

    @Column(name = "status", nullable = false, length = 20)
    private String status;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected Organization() {}

    public Organization(UUID id, String code, String name) {
        this.id = id;
        this.code = code.toUpperCase();
        this.name = name;
        this.status = "ACTIVE";
        this.createdAt = Instant.now();
    }

    public boolean isActive() { return "ACTIVE".equals(status); }
    public UUID getId() { return id; }
    public String getCode() { return code; }
    public String getName() { return name; }
}
