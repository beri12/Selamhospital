package health.selam.hms.patient.service;

import health.selam.hms.common.audit.Audited;
import health.selam.hms.common.error.AccessDeniedDomainException;
import health.selam.hms.common.error.ConflictException;
import health.selam.hms.common.error.NotFoundException;
import health.selam.hms.common.outbox.OutboxRecorder;
import health.selam.hms.common.tenant.TenantContext;
import health.selam.hms.patient.domain.IdentifierType;
import health.selam.hms.common.facility.FacilityReference;
import health.selam.hms.common.facility.FacilityReferences;
import health.selam.hms.patient.domain.MasterIdentifier;
import health.selam.hms.patient.repository.PatientIdentifierRepository;
import health.selam.hms.patient.domain.Patient;
import health.selam.hms.patient.domain.PatientIdentifier;
import health.selam.hms.patient.domain.PatientStatus;
import health.selam.hms.patient.dto.DuplicateCandidate;
import health.selam.hms.patient.dto.MergeRequest;
import health.selam.hms.patient.dto.PatientResponse;
import health.selam.hms.patient.dto.RegisterPatientRequest;
import health.selam.hms.patient.dto.UpdatePatientRequest;
import health.selam.hms.patient.event.PatientEvents;
import health.selam.hms.patient.repository.PatientRepository;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import health.selam.hms.patient.dto.PatientSummary;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PatientService {

    private static final Logger log = LoggerFactory.getLogger(PatientService.class);

    private final PatientRepository repository;
    private final DuplicateDetectionService duplicates;
    private final MedicalRecordNumberGenerator mrnGenerator;
    private final OutboxRecorder outbox;
    private final PatientIdentifierRepository identifiers;
    private final FacilityReferences facilities;

    public PatientService(PatientRepository repository,
                          DuplicateDetectionService duplicates,
                          MedicalRecordNumberGenerator mrnGenerator,
                          OutboxRecorder outbox,
                          PatientIdentifierRepository identifiers,
                          FacilityReferences facilities) {
        this.identifiers = identifiers;
        this.facilities = facilities;
        this.repository = repository;
        this.duplicates = duplicates;
        this.mrnGenerator = mrnGenerator;
        this.outbox = outbox;
    }

    /**
     * Registration. The caller may force the creation of a record that looks
     * like a duplicate, which is sometimes correct, for instance two brothers
     * with the same name and the same household phone, but the decision is
     * explicit and it is audited.
     */
    @Transactional
    @Audited(action = "PATIENT_REGISTER", resourceType = "patient")
    public PatientResponse register(RegisterPatientRequest request, boolean acceptPossibleDuplicate) {
        TenantContext.Principal principal = TenantContext.require();
        UUID facilityId = request.primaryFacilityId() != null ? request.primaryFacilityId() : principal.facilityId();
        if (facilityId == null) {
            throw new ConflictException("NO_FACILITY_SELECTED", "Choose the facility you are working at first.");
        }
        requireFacilityAccess(facilityId);
        FacilityReference facility = facilities.requireOpen(principal.organizationId(), facilityId,
                "Patients cannot be registered there.");

        List<DuplicateCandidate> candidates = duplicates.findCandidates(principal.organizationId(), request);
        boolean strongMatch = candidates.stream().anyMatch(c -> c.scorePercent() >= 85);
        if (strongMatch && !acceptPossibleDuplicate) {
            throw new ConflictException("POSSIBLE_DUPLICATE",
                    "A very similar patient already exists. Open the match or confirm that this is a new person.");
        }

        UUID patientId = UUID.randomUUID();
        Patient patient = Patient.register(
                patientId, principal.organizationId(), facilityId, principal.userId(),
                request.firstName(), request.middleName(), request.lastName(),
                request.dateOfBirth(), request.dateOfBirthEstimated(), request.sex(),
                request.phone(), request.email(), request.nationalIdentifier(), request.preferredLanguage());

        String mrn = mrnGenerator.next(facilityId, facility.code());
        String master = unusedMasterIdentifier();
        patient.addIdentifier(new PatientIdentifier(UUID.randomUUID(), facilityId, IdentifierType.MRN, mrn));
        patient.addIdentifier(new PatientIdentifier(UUID.randomUUID(), null, IdentifierType.MASTER, master));
        if (request.nationalIdentifier() != null && !request.nationalIdentifier().isBlank()) {
            patient.addIdentifier(new PatientIdentifier(UUID.randomUUID(), null,
                    IdentifierType.FAYDA, request.nationalIdentifier()));
        }

        repository.save(patient);
        outbox.record(PatientEvents.AGGREGATE, patientId, "PatientRegistered", 1,
                PatientEvents.PatientRegistered.of(principal.organizationId(), facilityId, patientId, mrn, master));

        log.info("Registered patient {} with {} at facility {}", patientId, mrn, facilityId);
        return PatientResponse.from(patient);
    }

    @Transactional(readOnly = true)
    @Audited(action = "PATIENT_READ", resourceType = "patient")
    public PatientResponse findById(UUID patientId) {
        Patient patient = load(patientId);
        if (patient.getPrimaryFacilityId() != null
                && !TenantContext.canAccessFacility(patient.getPrimaryFacilityId())) {
            throw new AccessDeniedDomainException(
                    "This record belongs to another branch. Ask for cross branch access or use break glass.");
        }
        return PatientResponse.from(patient);
    }

    /**
     * Patients by identifier, for lists such as a day's appointments. The
     * branch rule applies to each: a record the user cannot read comes back
     * restricted. Identifiers of another organisation, or none, are left out.
     */
    @Transactional(readOnly = true)
    public List<PatientSummary> summaries(Collection<UUID> ids) {
        LocalDate today = LocalDate.now();
        return repository.findByOrganizationIdAndIdIn(TenantContext.organizationId(), ids).stream()
                .map(p -> p.getPrimaryFacilityId() != null && !TenantContext.canAccessFacility(p.getPrimaryFacilityId())
                        ? PatientSummary.restricted(p.getId()) : PatientSummary.of(p, today))
                .toList();
    }

    @Transactional(readOnly = true)
    public Page<PatientResponse> search(String term, Pageable pageable) {
        if (term == null || term.trim().length() < 2) {
            throw new ConflictException("SEARCH_TOO_SHORT", "Enter at least two characters to search.");
        }
        return repository.search(TenantContext.organizationId(), term.trim(), pageable)
                .map(PatientResponse::from);
    }

    @Transactional(readOnly = true)
    public List<DuplicateCandidate> checkForDuplicates(RegisterPatientRequest request) {
        return duplicates.findCandidates(TenantContext.organizationId(), request);
    }

    @Transactional
    @Audited(action = "PATIENT_UPDATE", resourceType = "patient")
    public PatientResponse update(UUID patientId, UpdatePatientRequest request) {
        TenantContext.Principal principal = TenantContext.require();
        Patient patient = load(patientId);
        patient.updateDemographics(request.firstName(), request.middleName(), request.lastName(),
                request.phone(), request.email(), request.preferredLanguage(), principal.userId());
        outbox.record(PatientEvents.AGGREGATE, patientId, "PatientUpdated", 1,
                PatientEvents.PatientUpdated.of(principal.organizationId(), principal.facilityId(), patientId));
        return PatientResponse.from(patient);
    }

    /**
     * Merge. The duplicate is kept and marked, never deleted, so that an
     * identifier printed on an old card still resolves to the right person.
     */
    @Transactional
    @Audited(action = "PATIENT_MERGE", resourceType = "patient")
    public PatientResponse merge(MergeRequest request) {
        TenantContext.Principal principal = TenantContext.require();
        if (request.survivingPatientId().equals(request.duplicatePatientId())) {
            throw new ConflictException("MERGE_SAME_RECORD", "A record cannot be merged into itself.");
        }
        Patient surviving = load(request.survivingPatientId());
        Patient duplicate = load(request.duplicatePatientId());
        if (duplicate.getStatus() == PatientStatus.MERGED) {
            throw new ConflictException("ALREADY_MERGED", "That record has already been merged.");
        }

        duplicate.mergeInto(surviving.getId(), principal.userId());
        outbox.record(PatientEvents.AGGREGATE, duplicate.getId(), "PatientMerged", 1,
                PatientEvents.PatientMerged.of(principal.organizationId(), principal.facilityId(),
                        duplicate.getId(), surviving.getId(), request.reason()));

        log.info("Merged patient {} into {} by {}", duplicate.getId(), surviving.getId(), principal.userId());
        return PatientResponse.from(surviving);
    }

    /**
     * A fresh master identifier. Collisions are vanishingly rare (one in a
     * trillion per draw at first), but the value is printed on a card for life,
     * so it is checked rather than assumed. The unique index is the final guard.
     */
    private String unusedMasterIdentifier() {
        for (int attempt = 0; attempt < 5; attempt++) {
            String candidate = MasterIdentifier.generate();
            if (!identifiers.existsByIdentifierTypeAndIdentifierValueAndFacilityIdIsNull(
                    IdentifierType.MASTER, candidate)) {
                return candidate;
            }
        }
        throw new IllegalStateException("No unused master identifier after five draws");
    }

    private Patient load(UUID patientId) {
        return repository.findByIdAndOrganizationId(patientId, TenantContext.organizationId())
                .orElseThrow(() -> new NotFoundException("PATIENT_NOT_FOUND", "No patient with that identifier."));
    }

    private void requireFacilityAccess(UUID facilityId) {
        if (facilityId != null && !TenantContext.canAccessFacility(facilityId)) {
            throw new AccessDeniedDomainException("You are not assigned to that facility.");
        }
    }
}
