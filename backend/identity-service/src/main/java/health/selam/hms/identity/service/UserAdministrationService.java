package health.selam.hms.identity.service;

import health.selam.hms.common.audit.Audited;
import health.selam.hms.common.error.AccessDeniedDomainException;
import health.selam.hms.common.error.ConflictException;
import health.selam.hms.common.error.NotFoundException;
import health.selam.hms.common.outbox.OutboxRecorder;
import health.selam.hms.common.tenant.TenantContext;
import health.selam.hms.identity.api.dto.AuthDtos;
import health.selam.hms.identity.api.dto.UserDtos;
import health.selam.hms.identity.domain.Permission;
import health.selam.hms.identity.domain.Role;
import health.selam.hms.identity.domain.SystemRole;
import health.selam.hms.identity.domain.UserAccount;
import health.selam.hms.identity.event.IdentityEvents;
import health.selam.hms.identity.repository.IdentityRepositories.LoginAttemptRepository;
import health.selam.hms.identity.repository.IdentityRepositories.PermissionRepository;
import health.selam.hms.identity.repository.IdentityRepositories.RoleRepository;
import health.selam.hms.identity.repository.IdentityRepositories.SessionRepository;
import health.selam.hms.identity.repository.IdentityRepositories.UserRepository;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Account administration inside one organisation.
 *
 * Two rules stop privilege escalation, and both are checked here rather than
 * in a controller so that every path applies them:
 *
 * 1. Rank. An administrator can grant, or act on someone holding, only roles
 *    ranked below their own highest role. A hospital administrator cannot
 *    create an organisation administrator, nor suspend one.
 * 2. Facility. An administrator below organisation level can only grant
 *    facilities they hold themselves, and can only act on users whose every
 *    facility they hold.
 *
 * Every facility granted must also exist in the organisation and be open
 * ({@link FacilityAccess}).
 */
@Service
public class UserAdministrationService {

    private static final int ORGANISATION_LEVEL = SystemRole.ORG_ADMIN.rank();

    private final UserRepository users;
    private final RoleRepository roles;
    private final PermissionRepository permissions;
    private final SessionRepository sessions;
    private final LoginAttemptRepository attempts;
    private final PasswordEncoder passwordEncoder;
    private final PasswordPolicy passwordPolicy;
    private final AuthenticationService authentication;
    private final MfaService mfa;
    private final OutboxRecorder outbox;
    private final SecurityEvents securityEvents;
    private final FacilityAccess facilityAccess;

    public UserAdministrationService(UserRepository users, RoleRepository roles, PermissionRepository permissions,
                                     SessionRepository sessions, LoginAttemptRepository attempts,
                                     PasswordEncoder passwordEncoder, PasswordPolicy passwordPolicy,
                                     AuthenticationService authentication, MfaService mfa,
                                     OutboxRecorder outbox, SecurityEvents securityEvents,
                                     FacilityAccess facilityAccess) {
        this.users = users;
        this.roles = roles;
        this.permissions = permissions;
        this.sessions = sessions;
        this.attempts = attempts;
        this.passwordEncoder = passwordEncoder;
        this.passwordPolicy = passwordPolicy;
        this.authentication = authentication;
        this.mfa = mfa;
        this.outbox = outbox;
        this.securityEvents = securityEvents;
        this.facilityAccess = facilityAccess;
    }

    @Transactional
    public UserDtos.CreatedUserResponse create(UserDtos.CreateUserRequest request) {
        TenantContext.Principal actor = TenantContext.require();
        Instant now = Instant.now();
        String username = UserAccount.normaliseUsername(request.username());
        if (users.existsByOrganizationIdAndUsername(actor.organizationId(), username)) {
            throw new ConflictException("USERNAME_TAKEN", "That username is already in use in this organisation.");
        }
        Set<Role> granted = resolveGrantableRoles(actor, request.roles());
        Set<UUID> facilities = request.facilityIds() == null ? Set.of() : request.facilityIds();
        requireGrantableFacilities(actor, facilities, request.primaryFacilityId());
        facilityAccess.requireGrantable(actor.organizationId(), facilities);

        String temporary = passwordPolicy.generateTemporary();
        UserAccount user = UserAccount.create(UUID.randomUUID(), actor.organizationId(), username,
                request.fullName(), blankToNull(request.email()), blankToNull(request.phone()),
                passwordEncoder.encode(temporary));
        user.replaceRoles(granted);
        user.replaceFacilities(facilities, request.primaryFacilityId());
        users.save(user);

        outbox.record(IdentityEvents.AGGREGATE, user.getId(), "UserCreated", 1,
                new IdentityEvents.UserCreated(user.getId(), user.getOrganizationId(), user.getUsername(),
                        List.copyOf(user.roleCodes()), List.copyOf(user.facilityIds())));
        recordStaff(user);
        securityEvents.record("USER_CREATE", actor.userId(), actor.organizationId(), actor.facilityId(), user.getId());
        return new UserDtos.CreatedUserResponse(UserDtos.UserView.from(user, now), temporary);
    }

    @Transactional(readOnly = true)
    public Page<UserDtos.UserView> search(String term, Pageable pageable) {
        Instant now = Instant.now();
        String clean = term == null || term.isBlank() ? null : term.trim();
        return users.search(TenantContext.organizationId(), clean, pageable).map(u -> UserDtos.UserView.from(u, now));
    }

    @Transactional(readOnly = true)
    @Audited(action = "USER_READ", resourceType = "user")
    public UserDtos.UserView get(UUID userId) {
        return UserDtos.UserView.from(load(userId), Instant.now());
    }

    @Transactional
    @Audited(action = "USER_UPDATE", resourceType = "user")
    public UserDtos.UserView update(UUID userId, UserDtos.UpdateUserRequest request) {
        UserAccount user = load(userId);
        requireCanManage(TenantContext.require(), user, false);
        user.updateProfile(request.fullName(), blankToNull(request.email()), blankToNull(request.phone()), Instant.now());
        recordStaff(user);
        return UserDtos.UserView.from(user, Instant.now());
    }

    /** Suspension also ends every session, so the user is out within one access token lifetime. */
    @Transactional
    @Audited(action = "USER_SUSPEND", resourceType = "user")
    public UserDtos.UserView suspend(UUID userId, String reason) {
        TenantContext.Principal actor = TenantContext.require();
        UserAccount user = load(userId);
        requireCanManage(actor, user, true);
        Instant now = Instant.now();
        user.suspend(now);
        authentication.endAllSessions(userId, null, "ACCOUNT_SUSPENDED", now);
        outbox.record(IdentityEvents.AGGREGATE, userId, "UserSuspended", 1,
                new IdentityEvents.UserStatusChanged(userId, user.getOrganizationId(), "SUSPENDED", reason));
        recordStaff(user);
        return UserDtos.UserView.from(user, now);
    }

    @Transactional
    @Audited(action = "USER_ACTIVATE", resourceType = "user")
    public UserDtos.UserView activate(UUID userId) {
        UserAccount user = load(userId);
        requireCanManage(TenantContext.require(), user, true);
        Instant now = Instant.now();
        user.activate(now);
        outbox.record(IdentityEvents.AGGREGATE, userId, "UserActivated", 1,
                new IdentityEvents.UserStatusChanged(userId, user.getOrganizationId(), "ACTIVE", null));
        recordStaff(user);
        return UserDtos.UserView.from(user, now);
    }

    @Transactional
    @Audited(action = "USER_UNLOCK", resourceType = "user")
    public UserDtos.UserView unlock(UUID userId) {
        UserAccount user = load(userId);
        requireCanManage(TenantContext.require(), user, false);
        user.unlock(Instant.now());
        return UserDtos.UserView.from(user, Instant.now());
    }

    @Transactional
    @Audited(action = "USER_PASSWORD_RESET", resourceType = "user")
    public UserDtos.CreatedUserResponse resetPassword(UUID userId) {
        UserAccount user = load(userId);
        requireCanManage(TenantContext.require(), user, true);
        Instant now = Instant.now();
        String temporary = passwordPolicy.generateTemporary();
        user.resetPassword(passwordEncoder.encode(temporary), now);
        authentication.endAllSessions(userId, null, "PASSWORD_RESET", now);
        return new UserDtos.CreatedUserResponse(UserDtos.UserView.from(user, now), temporary);
    }

    @Transactional
    @Audited(action = "USER_MFA_RESET", resourceType = "user")
    public void resetMfa(UUID userId) {
        UserAccount user = load(userId);
        requireCanManage(TenantContext.require(), user, true);
        mfa.resetForUser(userId);
        authentication.endAllSessions(userId, null, "MFA_RESET", Instant.now());
    }

    @Transactional
    @Audited(action = "USER_ROLES_CHANGE", resourceType = "user")
    public UserDtos.UserView replaceRoles(UUID userId, Set<String> roleCodes) {
        TenantContext.Principal actor = TenantContext.require();
        UserAccount user = load(userId);
        requireCanManage(actor, user, true);
        user.replaceRoles(resolveGrantableRoles(actor, roleCodes));
        recordAccessChange(user);
        return UserDtos.UserView.from(user, Instant.now());
    }

    @Transactional
    @Audited(action = "USER_FACILITIES_CHANGE", resourceType = "user")
    public UserDtos.UserView replaceFacilities(UUID userId, Set<UUID> facilityIds, UUID primary) {
        TenantContext.Principal actor = TenantContext.require();
        UserAccount user = load(userId);
        requireCanManage(actor, user, true);
        requireGrantableFacilities(actor, facilityIds, primary);
        // Only what is being added is checked: a facility that closed while the
        // user held it can stay, so removing other access is never blocked by it.
        Set<UUID> added = new HashSet<>(facilityIds);
        added.removeAll(user.facilityIds());
        if (primary != null && !primary.equals(user.primaryFacility().orElse(null))) {
            added.add(primary);
        }
        facilityAccess.requireGrantable(actor.organizationId(), added);
        user.replaceFacilities(facilityIds, primary);
        recordAccessChange(user);
        return UserDtos.UserView.from(user, Instant.now());
    }

    @Transactional(readOnly = true)
    @Audited(action = "USER_LOGIN_HISTORY_READ", resourceType = "user")
    public Page<UserDtos.LoginAttemptView> loginHistory(UUID userId, Pageable pageable) {
        load(userId);
        return attempts.findByUserIdOrderByAttemptedAtDesc(userId, pageable)
                .map(a -> new UserDtos.LoginAttemptView(a.getAttemptedAt(), a.isSuccessful(), a.getFailureReason(),
                        a.getIpAddress(), a.getUserAgent()));
    }

    @Transactional(readOnly = true)
    public List<AuthDtos.SessionView> sessions(UUID userId) {
        load(userId);
        return sessions.findByUserIdAndEndedAtIsNullOrderByStartedAtDesc(userId).stream()
                .map(s -> AuthenticationService.view(s, null)).toList();
    }

    /** Remote sign-out of one device, for a lost phone or a shared workstation left signed in. */
    @Transactional
    @Audited(action = "USER_SESSION_END", resourceType = "user")
    public void endSession(UUID userId, UUID sessionId) {
        UserAccount user = load(userId);
        requireCanManage(TenantContext.require(), user, false);
        authentication.endSession(userId, sessionId, "ENDED_BY_ADMINISTRATOR");
    }

    @Transactional(readOnly = true)
    public List<UserDtos.RoleView> roles() {
        return roles.findByOrganizationIdOrderByCode(TenantContext.organizationId()).stream()
                .map(UserDtos.RoleView::from).toList();
    }

    @Transactional(readOnly = true)
    public List<UserDtos.PermissionView> permissionCatalogue() {
        return permissions.findAllByOrderByCode().stream()
                .map(p -> new UserDtos.PermissionView(p.getCode(), p.getDescription())).toList();
    }

    @Transactional
    @Audited(action = "ROLE_PERMISSIONS_CHANGE", resourceType = "role")
    public UserDtos.RoleView replaceRolePermissions(String roleCode, Set<String> permissionCodes) {
        TenantContext.Principal actor = TenantContext.require();
        Role role = roles.findByOrganizationIdAndCode(actor.organizationId(), roleCode)
                .orElseThrow(() -> new NotFoundException("ROLE_NOT_FOUND", "No role with that code."));
        if (SystemRole.SUPER_ADMIN.name().equals(role.getCode())) {
            throw new AccessDeniedDomainException("The platform administrator role cannot be changed.");
        }
        if (SystemRole.rankOf(role.getCode()) >= rankOf(actor)) {
            throw new AccessDeniedDomainException("You can only change roles ranked below your own.");
        }
        List<Permission> found = permissions.findByCodeIn(permissionCodes);
        if (found.size() != permissionCodes.size()) {
            Set<String> known = found.stream().map(Permission::getCode).collect(Collectors.toSet());
            Set<String> unknown = new HashSet<>(permissionCodes);
            unknown.removeAll(known);
            throw new ConflictException("UNKNOWN_PERMISSION", "Unknown permission: " + String.join(", ", unknown));
        }
        role.replacePermissions(new HashSet<>(found));
        return UserDtos.RoleView.from(role);
    }

    private void recordAccessChange(UserAccount user) {
        outbox.record(IdentityEvents.AGGREGATE, user.getId(), "UserAccessChanged", 1,
                new IdentityEvents.UserAccessChanged(user.getId(), user.getOrganizationId(),
                        List.copyOf(user.roleCodes()), List.copyOf(user.facilityIds())));
        recordStaff(user);
    }

    private void recordStaff(UserAccount user) {
        outbox.record(IdentityEvents.STAFF, user.getId(), "StaffChanged", 1,
                new IdentityEvents.StaffChanged(user.getId(), user.getOrganizationId(), user.getFullName(),
                        user.roleCodes().stream().sorted().toList(), user.facilityIds().stream().sorted().toList(),
                        user.getStatus().name()));
    }

    private Set<Role> resolveGrantableRoles(TenantContext.Principal actor, Set<String> requested) {
        int actorRank = rankOf(actor);
        for (String code : requested) {
            int rank = SystemRole.rankOf(code);
            boolean allowed = rank < actorRank || actorRank == SystemRole.SUPER_ADMIN.rank();
            if (!allowed) {
                throw new AccessDeniedDomainException("You cannot grant the role " + code + ".");
            }
        }
        List<Role> found = roles.findByOrganizationIdAndCodeIn(actor.organizationId(), requested);
        if (found.size() != requested.size()) {
            Set<String> known = found.stream().map(Role::getCode).collect(Collectors.toSet());
            Set<String> unknown = new HashSet<>(requested);
            unknown.removeAll(known);
            throw new ConflictException("UNKNOWN_ROLE", "Unknown role: " + String.join(", ", unknown));
        }
        return new HashSet<>(found);
    }

    private void requireGrantableFacilities(TenantContext.Principal actor, Set<UUID> facilities, UUID primary) {
        if (primary != null && !facilities.contains(primary)) {
            throw new ConflictException("PRIMARY_FACILITY_NOT_ASSIGNED",
                    "The primary facility must be one of the assigned facilities.");
        }
        if (rankOf(actor) >= ORGANISATION_LEVEL) {
            return;
        }
        if (facilities.isEmpty()) {
            throw new AccessDeniedDomainException("Only an organisation administrator can create an account "
                    + "with no facility.");
        }
        for (UUID f : facilities) {
            if (!actor.allowedFacilities().contains(f)) {
                throw new AccessDeniedDomainException("You can only grant facilities you are assigned to.");
            }
        }
    }

    private void requireCanManage(TenantContext.Principal actor, UserAccount target, boolean changesAccess) {
        if (changesAccess && actor.userId().equals(target.getId())) {
            throw new AccessDeniedDomainException("You cannot change your own access. Ask another administrator.");
        }
        int actorRank = rankOf(actor);
        int targetRank = target.roleCodes().stream().mapToInt(SystemRole::rankOf).max().orElse(0);
        if (targetRank >= actorRank && actorRank != SystemRole.SUPER_ADMIN.rank()) {
            throw new AccessDeniedDomainException("You cannot manage an account with an equal or higher role.");
        }
        if (actorRank < ORGANISATION_LEVEL) {
            Set<UUID> targetFacilities = target.facilityIds();
            if (targetFacilities.isEmpty() || !actor.allowedFacilities().containsAll(targetFacilities)) {
                throw new AccessDeniedDomainException("That account works at facilities you are not assigned to.");
            }
        }
    }

    private static int rankOf(TenantContext.Principal actor) {
        return actor.roles().stream().mapToInt(SystemRole::rankOf).max().orElse(0);
    }

    private UserAccount load(UUID userId) {
        return users.findByIdAndOrganizationId(userId, TenantContext.organizationId())
                .orElseThrow(() -> new NotFoundException("USER_NOT_FOUND", "No user with that identifier."));
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
