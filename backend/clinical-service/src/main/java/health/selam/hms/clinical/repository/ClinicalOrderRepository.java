package health.selam.hms.clinical.repository;

import health.selam.hms.clinical.domain.ClinicalOrder;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ClinicalOrderRepository extends JpaRepository<ClinicalOrder, UUID> {

    List<ClinicalOrder> findByEncounterIdOrderByOrderedAtAsc(UUID encounterId);
}
