package health.selam.hms.patient.repository;

import health.selam.hms.patient.domain.IdentifierType;
import health.selam.hms.patient.domain.PatientIdentifier;
import java.util.Optional;
import java.util.UUID;
import health.selam.hms.patient.domain.Patient;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PatientIdentifierRepository extends JpaRepository<PatientIdentifier, UUID> {

    Optional<PatientIdentifier> findByIdentifierTypeAndIdentifierValueAndFacilityId(
            IdentifierType type, String value, UUID facilityId);

    boolean existsByIdentifierTypeAndIdentifierValueAndFacilityId(
            IdentifierType type, String value, UUID facilityId);

    boolean existsByIdentifierTypeAndIdentifierValueAndFacilityIdIsNull(IdentifierType type, String value);

    /** An organisation wide identifier (master, national), only within the caller's organisation. */
    @Query("""
           select i.patient from PatientIdentifier i
           where i.identifierType = :type and i.identifierValue = :value and i.facilityId is null
             and i.patient.organizationId = :org
           """)
    Optional<Patient> findOrganizationWide(@Param("org") UUID organizationId, @Param("type") IdentifierType type,
                                           @Param("value") String value);

    /** A facility scoped identifier (an MRN), only at that facility and within the caller's organisation. */
    @Query("""
           select i.patient from PatientIdentifier i
           where i.identifierType = :type and i.identifierValue = :value and i.facilityId = :facility
             and i.patient.organizationId = :org
           """)
    Optional<Patient> findAtFacility(@Param("org") UUID organizationId, @Param("facility") UUID facilityId,
                                     @Param("type") IdentifierType type, @Param("value") String value);
}
