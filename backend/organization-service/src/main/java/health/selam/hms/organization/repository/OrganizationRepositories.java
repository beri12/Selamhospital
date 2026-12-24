package health.selam.hms.organization.repository;

import health.selam.hms.organization.domain.BillableService;
import health.selam.hms.organization.domain.Department;
import health.selam.hms.organization.domain.Facility;
import health.selam.hms.organization.domain.Location;
import health.selam.hms.organization.domain.OrganizationProfile;
import health.selam.hms.organization.domain.PayerCategory;
import health.selam.hms.organization.domain.RecordStatus;
import health.selam.hms.organization.domain.ServiceCategory;
import health.selam.hms.organization.domain.Tariff;
import health.selam.hms.organization.domain.TariffStatus;
import jakarta.persistence.LockModeType;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Every finder takes the organisation, so a query can never cross tenants by omission. */
public final class OrganizationRepositories {

    private OrganizationRepositories() {}

    public interface ProfileRepository extends JpaRepository<OrganizationProfile, UUID> {}

    public interface FacilityRepository extends JpaRepository<Facility, UUID> {

        Optional<Facility> findByIdAndOrganizationId(UUID id, UUID organizationId);

        boolean existsByOrganizationIdAndCode(UUID organizationId, String code);

        List<Facility> findByOrganizationIdOrderByName(UUID organizationId);

        List<Facility> findByOrganizationIdAndStatusOrderByName(UUID organizationId, RecordStatus status);

        boolean existsByParentIdAndStatus(UUID parentId, RecordStatus status);
    }

    public interface DepartmentRepository extends JpaRepository<Department, UUID> {

        Optional<Department> findByIdAndOrganizationId(UUID id, UUID organizationId);

        boolean existsByFacilityIdAndCode(UUID facilityId, String code);

        List<Department> findByFacilityIdAndOrganizationIdOrderByName(UUID facilityId, UUID organizationId);

        boolean existsByFacilityIdAndStatus(UUID facilityId, RecordStatus status);
    }

    public interface LocationRepository extends JpaRepository<Location, UUID> {

        Optional<Location> findByIdAndOrganizationId(UUID id, UUID organizationId);

        boolean existsByFacilityIdAndCode(UUID facilityId, String code);

        List<Location> findByFacilityIdAndOrganizationIdOrderByName(UUID facilityId, UUID organizationId);

        List<Location> findByDepartmentIdAndOrganizationIdOrderByName(UUID departmentId, UUID organizationId);

        boolean existsByDepartmentIdAndStatus(UUID departmentId, RecordStatus status);
    }

    public interface BillableServiceRepository extends JpaRepository<BillableService, UUID> {

        Optional<BillableService> findByIdAndOrganizationId(UUID id, UUID organizationId);

        Optional<BillableService> findByOrganizationIdAndCode(UUID organizationId, String code);

        boolean existsByOrganizationIdAndCode(UUID organizationId, String code);

        List<BillableService> findByOrganizationIdOrderByCode(UUID organizationId);

        List<BillableService> findByOrganizationIdAndCategoryOrderByCode(UUID organizationId, ServiceCategory category);

        /** Serialises approvals for one service, so two approvals cannot both pass the overlap check. */
        @Lock(LockModeType.PESSIMISTIC_WRITE)
        @Query("select s from BillableService s where s.id = :id and s.organizationId = :org")
        Optional<BillableService> lockForPricing(@Param("id") UUID id, @Param("org") UUID organizationId);
    }

    public interface TariffRepository extends JpaRepository<Tariff, UUID> {

        Optional<Tariff> findByIdAndOrganizationId(UUID id, UUID organizationId);

        List<Tariff> findByOrganizationIdAndServiceIdOrderByEffectiveFromDesc(UUID organizationId, UUID serviceId);

        List<Tariff> findByOrganizationIdAndStatusOrderByCreatedAtDesc(UUID organizationId, TariffStatus status);

        // Nullable UUID parameters cannot be typed by PostgreSQL, so organisation-wide
        // and facility tariffs have a query each.

        @Query("""
                select t from Tariff t
                where t.organizationId = :org and t.serviceId = :service and t.payerCategory = :payer
                  and t.status = health.selam.hms.organization.domain.TariffStatus.APPROVED
                  and t.facilityId is null
                order by t.effectiveFrom
                """)
        List<Tariff> findApprovedOrganizationWide(@Param("org") UUID organizationId, @Param("service") UUID serviceId,
                                                  @Param("payer") PayerCategory payer);

        @Query("""
                select t from Tariff t
                where t.organizationId = :org and t.serviceId = :service and t.payerCategory = :payer
                  and t.status = health.selam.hms.organization.domain.TariffStatus.APPROVED
                  and t.facilityId = :facility
                order by t.effectiveFrom
                """)
        List<Tariff> findApprovedForFacility(@Param("org") UUID organizationId, @Param("service") UUID serviceId,
                                             @Param("payer") PayerCategory payer, @Param("facility") UUID facilityId);

        @Query("""
                select t from Tariff t
                where t.organizationId = :org and t.serviceId = :service and t.payerCategory = :payer
                  and t.status = health.selam.hms.organization.domain.TariffStatus.APPROVED
                  and (t.facilityId is null or t.facilityId = :facility)
                  and t.effectiveFrom <= :on and (t.effectiveTo is null or t.effectiveTo >= :on)
                """)
        List<Tariff> findApplicableAtFacility(@Param("org") UUID organizationId, @Param("service") UUID serviceId,
                                              @Param("payer") PayerCategory payer, @Param("facility") UUID facilityId,
                                              @Param("on") LocalDate on);

        @Query("""
                select t from Tariff t
                where t.organizationId = :org and t.serviceId = :service and t.payerCategory = :payer
                  and t.status = health.selam.hms.organization.domain.TariffStatus.APPROVED
                  and t.facilityId is null
                  and t.effectiveFrom <= :on and (t.effectiveTo is null or t.effectiveTo >= :on)
                """)
        List<Tariff> findApplicableOrganizationWide(@Param("org") UUID organizationId, @Param("service") UUID serviceId,
                                                    @Param("payer") PayerCategory payer, @Param("on") LocalDate on);
    }
}
