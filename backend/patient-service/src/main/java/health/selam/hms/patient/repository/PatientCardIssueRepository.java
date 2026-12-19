package health.selam.hms.patient.repository;

import health.selam.hms.patient.domain.PatientCardIssue;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PatientCardIssueRepository extends JpaRepository<PatientCardIssue, UUID> {

    List<PatientCardIssue> findByOrganizationIdAndPatientIdOrderByIssueNumberDesc(UUID organizationId,
                                                                                 UUID patientId);

    @Query("select coalesce(max(c.issueNumber), 0) from PatientCardIssue c where c.patientId = :patient")
    int lastIssueNumber(@Param("patient") UUID patientId);
}
