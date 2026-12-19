package health.selam.hms.clinical.repository;

import health.selam.hms.clinical.domain.Diagnosis;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DiagnosisRepository extends JpaRepository<Diagnosis, UUID> {

    List<Diagnosis> findByEncounterId(UUID encounterId);
}
