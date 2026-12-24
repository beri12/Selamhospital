package health.selam.hms.identity.service;

import health.selam.hms.identity.config.IdentityProperties;
import health.selam.hms.identity.domain.Organization;
import health.selam.hms.identity.domain.Role;
import health.selam.hms.identity.domain.SystemRole;
import health.selam.hms.identity.domain.UserAccount;
import health.selam.hms.identity.repository.IdentityRepositories.OrganizationRepository;
import health.selam.hms.identity.repository.IdentityRepositories.RoleRepository;
import health.selam.hms.identity.repository.IdentityRepositories.UserRepository;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Creates the first organisation and its platform administrator, once, from
 * environment settings. There is no built-in default account: if the settings
 * are absent nothing is created. The administrator must change the password at
 * first sign-in, so the value in the environment stops working immediately.
 */
@Component
public class BootstrapAdministrator implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(BootstrapAdministrator.class);

    private final IdentityProperties props;
    private final OrganizationRepository organizations;
    private final OrganizationProvisioner provisioner;
    private final UserRepository users;
    private final RoleRepository roles;
    private final PasswordEncoder passwordEncoder;
    private final PasswordPolicy passwordPolicy;

    public BootstrapAdministrator(IdentityProperties props, OrganizationRepository organizations,
                                  OrganizationProvisioner provisioner, UserRepository users, RoleRepository roles,
                                  PasswordEncoder passwordEncoder, PasswordPolicy passwordPolicy) {
        this.props = props;
        this.organizations = organizations;
        this.provisioner = provisioner;
        this.users = users;
        this.roles = roles;
        this.passwordEncoder = passwordEncoder;
        this.passwordPolicy = passwordPolicy;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        IdentityProperties.Bootstrap b = props.bootstrap();
        if (!b.configured()) {
            return;
        }
        if (organizations.findByCode(b.organizationCode().toUpperCase()).isPresent()) {
            return; // already bootstrapped; the settings can now be removed from the environment
        }
        passwordPolicy.check(b.adminPassword(), b.adminUsername());
        Organization organization = provisioner.provision(UUID.randomUUID(), b.organizationCode(), b.organizationName());
        Role superAdmin = roles.findByOrganizationIdAndCode(organization.getId(), SystemRole.SUPER_ADMIN.name())
                .orElseThrow();
        UserAccount admin = UserAccount.create(UUID.randomUUID(), organization.getId(), b.adminUsername(),
                b.adminFullName(), null, null, passwordEncoder.encode(b.adminPassword()));
        admin.replaceRoles(Set.of(superAdmin));
        users.save(admin);
        log.warn("Bootstrapped organisation {} with administrator {}. Remove the bootstrap settings from the "
                + "environment; the password must be changed at first sign-in.", organization.getCode(), admin.getId());
    }
}
