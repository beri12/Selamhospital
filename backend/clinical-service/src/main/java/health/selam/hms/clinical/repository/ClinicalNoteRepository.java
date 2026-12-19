package health.selam.hms.clinical.repository;

import health.selam.hms.clinical.domain.ClinicalNote;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ClinicalNoteRepository extends JpaRepository<ClinicalNote, UUID> {

    List<ClinicalNote> findByEncounterIdOrderByCreatedAtAsc(UUID encounterId);
}
