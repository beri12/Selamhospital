package health.selam.hms.laboratory.repository;

import health.selam.hms.laboratory.domain.LabOrder;
import health.selam.hms.laboratory.domain.LabResult;
import health.selam.hms.laboratory.domain.LabSample;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

/** Repositories for the laboratory service, grouped so the layout stays readable. */
public final class LabRepositories {

    public interface LabOrderRepository extends JpaRepository<LabOrder, UUID> {

        Optional<LabOrder> findByIdAndOrganizationId(UUID id, UUID organizationId);

        Page<LabOrder> findByOrganizationIdAndFacilityIdAndStatusOrderByOrderedAtAsc(
                UUID organizationId, UUID facilityId, String status, Pageable pageable);

        List<LabOrder> findByPatientIdAndOrganizationIdOrderByOrderedAtDesc(UUID patientId, UUID organizationId);
    }

    public interface LabSampleRepository extends JpaRepository<LabSample, UUID> {

        Optional<LabSample> findByBarcodeAndOrganizationId(String barcode, UUID organizationId);

        List<LabSample> findByLabOrderId(UUID labOrderId);
    }

    public interface LabResultRepository extends JpaRepository<LabResult, UUID> {

        List<LabResult> findByLabOrderId(UUID labOrderId);

        Optional<LabResult> findByIdAndOrganizationId(UUID id, UUID organizationId);
    }

    private LabRepositories() {}
}
