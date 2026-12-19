package health.selam.hms.identity.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.UUID;

@Entity
@Table(name = "permissions")
public class Permission {

    @Id
    private UUID id;

    @Column(name = "code", nullable = false, length = 100)
    private String code;

    @Column(name = "description", nullable = false, length = 400)
    private String description;

    protected Permission() {}

    public UUID getId() { return id; }
    public String getCode() { return code; }
    public String getDescription() { return description; }
}
