package health.selam.hms.identity.service;

import health.selam.hms.common.error.ConflictException;
import health.selam.hms.identity.domain.Organization;
import health.selam.hms.identity.domain.Permission;
import health.selam.hms.identity.domain.Role;
import health.selam.hms.identity.domain.SystemRole;
import health.selam.hms.identity.repository.IdentityRepositories.OrganizationRepository;
import health.selam.hms.identity.repository.IdentityRepositories.PermissionRepository;
import health.selam.hms.identity.repository.IdentityRepositories.RoleRepository;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Creates an organisation's identity footprint: its reference row and its starting roles. */
@Service
public class OrganizationProvisioner {

    private final OrganizationRepository organizations;
    private final RoleRepository roles;
    private final PermissionRepository permissions;

    public OrganizationProvisioner(OrganizationRepository organizations, RoleRepository roles,
                                   PermissionRepository permissions) {
        this.organizations = organizations;
        this.roles = roles;
        this.permissions = permissions;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Organization provision(UUID organizationId, String code, String name) {
        if (!code.matches("[A-Za-z0-9-]{2,40}")) {
            throw new ConflictException("INVALID_ORGANIZATION_CODE",
                    "An organisation code is 2 to 40 letters, digits or hyphens.");
        }
        if (organizations.findByCode(code.toUpperCase()).isPresent()) {
            throw new ConflictException("ORGANIZATION_CODE_TAKEN", "That organisation code is already in use.");
        }
        Organization organization = organizations.save(new Organization(organizationId, code, name));
        List<Permission> catalogue = permissions.findAllByOrderByCode();
        for (SystemRole systemRole : SystemRole.values()) {
            Role role = new Role(UUID.randomUUID(), organizationId, systemRole.name(),
                    systemRole.displayName(), null, systemRole.clinical());
            Set<Permission> granted = new HashSet<>();
            for (Permission p : catalogue) {
                if (systemRole.defaultPermissions().contains("*")
                        || systemRole.defaultPermissions().contains(p.getCode())) {
                    granted.add(p);
                }
            }
            role.replacePermissions(granted);
            roles.save(role);
        }
        return organization;
    }
}
