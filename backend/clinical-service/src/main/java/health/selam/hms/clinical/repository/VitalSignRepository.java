package health.selam.hms.clinical.repository;

import health.selam.hms.clinical.domain.VitalSign;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface VitalSignRepository extends JpaRepository<VitalSign, UUID> {

    List<VitalSign> findByEncounterIdOrderByMeasuredAtDesc(UUID encounterId);

    List<VitalSign> findTop20ByPatientIdAndOrganizationIdOrderByMeasuredAtDesc(UUID patientId, UUID organizationId);
}
