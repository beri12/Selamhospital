package health.selam.hms.clinical.repository;

import health.selam.hms.clinical.domain.Encounter;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface EncounterRepository extends JpaRepository<Encounter, UUID> {

    Optional<Encounter> findByIdAndOrganizationId(UUID id, UUID organizationId);

    Page<Encounter> findByPatientIdAndOrganizationIdOrderByStartedAtDesc(
            UUID patientId, UUID organizationId, Pageable pageable);

    List<Encounter> findByClinicianIdAndOrganizationIdAndStatus(
            UUID clinicianId, UUID organizationId, health.selam.hms.clinical.domain.EncounterStatus status);
}
