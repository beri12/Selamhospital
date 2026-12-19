package health.selam.hms.clinical.repository;

import health.selam.hms.clinical.domain.Allergy;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AllergyRepository extends JpaRepository<Allergy, UUID> {

    List<Allergy> findByPatientIdAndOrganizationIdAndActiveTrue(UUID patientId, UUID organizationId);
}
