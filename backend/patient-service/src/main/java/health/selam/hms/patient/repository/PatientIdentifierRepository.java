package health.selam.hms.patient.repository;

import health.selam.hms.patient.domain.IdentifierType;
import health.selam.hms.patient.domain.PatientIdentifier;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PatientIdentifierRepository extends JpaRepository<PatientIdentifier, UUID> {

    Optional<PatientIdentifier> findByIdentifierTypeAndIdentifierValueAndFacilityId(
            IdentifierType type, String value, UUID facilityId);

    boolean existsByIdentifierTypeAndIdentifierValueAndFacilityId(
            IdentifierType type, String value, UUID facilityId);
}
