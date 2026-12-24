package health.selam.hms.identity.repository;

import health.selam.hms.identity.domain.AccessSession;
import health.selam.hms.identity.domain.LoginAttempt;
import health.selam.hms.identity.domain.MfaMethod;
import health.selam.hms.identity.domain.Organization;
import health.selam.hms.identity.domain.Permission;
import health.selam.hms.identity.domain.RefreshToken;
import health.selam.hms.identity.domain.Role;
import health.selam.hms.identity.domain.UserAccount;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Identity repositories. Every user lookup is scoped by organisation; there is
 * no query that finds a user across organisations.
 */
public final class IdentityRepositories {

    private IdentityRepositories() {}

    public interface OrganizationRepository extends JpaRepository<Organization, UUID> {
        Optional<Organization> findByCode(String code);
    }

    public interface UserRepository extends JpaRepository<UserAccount, UUID> {

        Optional<UserAccount> findByOrganizationIdAndUsername(UUID organizationId, String username);

        Optional<UserAccount> findByIdAndOrganizationId(UUID id, UUID organizationId);

        boolean existsByOrganizationIdAndUsername(UUID organizationId, String username);

        long countByOrganizationId(UUID organizationId);

        @Query("""
               select u from UserAccount u
               where u.organizationId = :org
                 and (:term is null
                      or lower(u.username) like lower(concat('%', cast(:term as string), '%'))
                      or lower(u.fullName) like lower(concat('%', cast(:term as string), '%')))
               """)
        Page<UserAccount> search(@Param("org") UUID organizationId, @Param("term") String term, Pageable pageable);
    }

    public interface RoleRepository extends JpaRepository<Role, UUID> {

        List<Role> findByOrganizationIdOrderByCode(UUID organizationId);

        List<Role> findByOrganizationIdAndCodeIn(UUID organizationId, Collection<String> codes);

        Optional<Role> findByOrganizationIdAndCode(UUID organizationId, String code);
    }

    public interface PermissionRepository extends JpaRepository<Permission, UUID> {

        List<Permission> findByCodeIn(Collection<String> codes);

        List<Permission> findAllByOrderByCode();
    }

    public interface SessionRepository extends JpaRepository<AccessSession, UUID> {

        List<AccessSession> findByUserIdAndEndedAtIsNullOrderByStartedAtDesc(UUID userId);

        Optional<AccessSession> findByIdAndUserId(UUID id, UUID userId);
    }

    public interface RefreshTokenRepository extends JpaRepository<RefreshToken, UUID> {

        /** Locked, so two refreshes racing with the same token cannot both rotate it. */
        @Lock(LockModeType.PESSIMISTIC_WRITE)
        Optional<RefreshToken> findByTokenHash(String tokenHash);

        @Modifying
        @Query("update RefreshToken t set t.revokedAt = :now where t.sessionId = :session and t.revokedAt is null")
        int revokeSession(@Param("session") UUID sessionId, @Param("now") Instant now);

        @Modifying
        @Query("update RefreshToken t set t.revokedAt = :now where t.sessionId in :sessions and t.revokedAt is null")
        int revokeSessions(@Param("sessions") Set<UUID> sessionIds, @Param("now") Instant now);
    }

    public interface MfaRepository extends JpaRepository<MfaMethod, UUID> {

        Optional<MfaMethod> findByUserIdAndMethodType(UUID userId, String methodType);
    }

    public interface LoginAttemptRepository extends JpaRepository<LoginAttempt, UUID> {

        Page<LoginAttempt> findByUserIdOrderByAttemptedAtDesc(UUID userId, Pageable pageable);
    }
}
