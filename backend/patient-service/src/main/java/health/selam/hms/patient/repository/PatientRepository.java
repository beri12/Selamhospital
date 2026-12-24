package health.selam.hms.patient.repository;

import health.selam.hms.patient.domain.Patient;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Every query is filtered on the organisation. There is deliberately no
 * findById that ignores tenancy, because that is how cross tenant leaks happen.
 */
public interface PatientRepository extends JpaRepository<Patient, UUID> {

    Optional<Patient> findByIdAndOrganizationId(UUID id, UUID organizationId);

    List<Patient> findByOrganizationIdAndIdIn(UUID organizationId, Collection<UUID> ids);

    /** Holds the patient row for the rest of the transaction, so two desks cannot number cards the same. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from Patient p where p.id = :id and p.organizationId = :org")
    Optional<Patient> lockByIdAndOrganizationId(@Param("id") UUID id, @Param("org") UUID organizationId);

    /** Any part of a name, the phone or national number, or a whole MRN such as BOLE-000001. */
    @Query("""
           select p from Patient p
           where p.organizationId = :org
             and p.status <> health.selam.hms.patient.domain.PatientStatus.MERGED
             and (
               lower(p.firstName) like lower(concat('%', :term, '%'))
               or lower(p.middleName) like lower(concat('%', :term, '%'))
               or lower(p.lastName) like lower(concat('%', :term, '%'))
               or p.phone like concat('%', :term, '%')
               or p.nationalIdentifier like concat('%', :term, '%')
               or exists (select 1 from PatientIdentifier i
                          where i.patient = p
                            and i.identifierType = health.selam.hms.patient.domain.IdentifierType.MRN
                            and i.identifierValue = upper(:term))
             )
           """)
    Page<Patient> search(@Param("org") UUID organizationId, @Param("term") String term, Pageable pageable);

    @Query("""
           select p from Patient p
           where p.organizationId = :org
             and p.status <> health.selam.hms.patient.domain.PatientStatus.MERGED
             and (
               (cast(:phone as string) is not null and p.phoneNormalized = :phone)
               or (cast(:nationalId as string) is not null and p.nationalIdentifier = :nationalId)
               or (cast(:dob as localdate) is not null and p.dateOfBirth = :dob
                   and lower(p.lastName) = lower(cast(:lastName as string)))
             )
           """)
    List<Patient> findPossibleDuplicates(@Param("org") UUID organizationId,
                                         @Param("phone") String phone,
                                         @Param("nationalId") String nationalIdentifier,
                                         @Param("dob") LocalDate dateOfBirth,
                                         @Param("lastName") String lastName);

    @Query("select count(p) from Patient p where p.organizationId = :org and p.primaryFacilityId = :facility")
    long countAtFacility(@Param("org") UUID organizationId, @Param("facility") UUID facilityId);
}
