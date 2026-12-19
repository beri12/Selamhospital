package health.selam.hms.patient.service;

import health.selam.hms.common.audit.Audited;
import health.selam.hms.common.error.AccessDeniedDomainException;
import health.selam.hms.common.error.ConflictException;
import health.selam.hms.common.error.DomainException;
import health.selam.hms.common.error.NotFoundException;
import health.selam.hms.common.tenant.TenantContext;
import health.selam.hms.patient.domain.CardIssueReason;
import health.selam.hms.patient.domain.IdentifierType;
import health.selam.hms.patient.domain.MasterIdentifier;
import health.selam.hms.patient.domain.Patient;
import health.selam.hms.patient.domain.PatientCardIssue;
import health.selam.hms.patient.domain.PatientIdentifier;
import health.selam.hms.patient.domain.PatientStatus;
import health.selam.hms.patient.dto.CardDtos.CardIssueView;
import health.selam.hms.patient.dto.CardDtos.CardView;
import health.selam.hms.patient.dto.CardDtos.LookupResponse;
import health.selam.hms.patient.dto.PatientResponse;
import health.selam.hms.patient.repository.PatientCardIssueRepository;
import health.selam.hms.patient.repository.PatientIdentifierRepository;
import health.selam.hms.patient.repository.PatientRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.Period;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Printing patient cards, and opening a record from a card at the desk.
 *
 * Both barcodes on the card carry the master identifier, not the MRN. MRNs are
 * numbered per facility and every facility starts at MRN-000001, so an MRN
 * barcode scanned at another branch would open a different person there. The
 * master identifier is unique across the organisation and carries a check
 * character. A typed MRN is still accepted, but only at the facility that
 * issued it.
 */
@Service
public class PatientCardService {

    /** A chain of merges longer than this is a data problem, not something to follow silently. */
    private static final int LONGEST_MERGE_CHAIN = 5;

    private final PatientRepository patients;
    private final PatientIdentifierRepository identifiers;
    private final PatientCardIssueRepository cards;
    private final Clock clock;

    public PatientCardService(PatientRepository patients, PatientIdentifierRepository identifiers,
                              PatientCardIssueRepository cards, Clock clock) {
        this.patients = patients;
        this.identifiers = identifiers;
        this.cards = cards;
        this.clock = clock;
    }

    @Transactional
    @Audited(action = "PATIENT_CARD_ISSUE", resourceType = "patient")
    public CardView issue(UUID patientId, CardIssueReason reason) {
        TenantContext.Principal principal = TenantContext.require();
        UUID facility = principal.facilityId();
        if (facility == null) {
            throw new ConflictException("NO_FACILITY_SELECTED", "Choose the facility you are working at first.");
        }
        Patient patient = patients.lockByIdAndOrganizationId(patientId, principal.organizationId())
                .orElseThrow(PatientCardService::notFound);
        requireAccess(patient);
        if (patient.getStatus() == PatientStatus.MERGED) {
            throw new ConflictException("PATIENT_MERGED",
                    "This record was merged into another. Print the card from the surviving record.");
        }
        if (patient.getStatus() == PatientStatus.DECEASED) {
            throw new ConflictException("PATIENT_DECEASED", "Cards are not printed for a deceased patient.");
        }
        String master = identifier(patient, IdentifierType.MASTER, null)
                .orElseThrow(() -> new ConflictException("NO_MASTER_IDENTIFIER",
                        "This record has no master identifier. Ask medical records to correct it."));

        int last = cards.lastIssueNumber(patient.getId());
        if (last == 0 && reason != CardIssueReason.FIRST) {
            throw new ConflictException("NO_CARD_YET", "This patient has no card yet. Print their first card.");
        }
        if (last > 0 && reason == CardIssueReason.FIRST) {
            throw new ConflictException("CARD_ALREADY_ISSUED",
                    "This patient already has a card. Say why it is being replaced.");
        }

        Optional<PatientIdentifier> mrn = mrnFor(patient, facility);
        Instant now = clock.instant();
        PatientCardIssue issue = cards.save(new PatientCardIssue(UUID.randomUUID(), principal.organizationId(),
                patient.getId(), facility, last + 1, reason, master,
                mrn.map(PatientIdentifier::getIdentifierValue).orElse(null), principal.userId(), now));

        LocalDate dob = patient.getDateOfBirth();
        Integer age = dob == null ? null : Period.between(dob, LocalDate.now(clock)).getYears();
        return new CardView(issue.getId(), issue.getIssueNumber(), reason, patient.getId(), patient.fullName(),
                patient.getSex(), dob, patient.isDateOfBirthEstimated(), age, master,
                issue.getMrn(), mrn.map(PatientIdentifier::getFacilityId).orElse(null), facility, now,
                principal.userId());
    }

    @Transactional(readOnly = true)
    @Audited(action = "PATIENT_CARD_HISTORY_READ", resourceType = "patient")
    public List<CardIssueView> history(UUID patientId) {
        UUID org = TenantContext.organizationId();
        Patient patient = patients.findByIdAndOrganizationId(patientId, org).orElseThrow(PatientCardService::notFound);
        requireAccess(patient);
        return cards.findByOrganizationIdAndPatientIdOrderByIssueNumberDesc(org, patientId).stream()
                .map(c -> new CardIssueView(c.getId(), c.getIssueNumber(), c.getReason(), c.getFacilityId(),
                        c.getMasterIdentifier(), c.getMrn(), c.getIssuedBy(), c.getIssuedAt()))
                .toList();
    }

    @Transactional(readOnly = true)
    @Audited(action = "PATIENT_LOOKUP", resourceType = "patient")
    public LookupResponse lookup(String scanned) {
        TenantContext.Principal principal = TenantContext.require();
        String value = MasterIdentifier.normalise(scanned);
        if (value.isEmpty()) {
            throw invalid();
        }
        Patient found;
        String matched;
        switch (MasterIdentifier.classify(value)) {
            case CURRENT, LEGACY -> {
                found = identifiers.findOrganizationWide(principal.organizationId(), IdentifierType.MASTER, value)
                        .orElseThrow(PatientCardService::unknownNumber);
                matched = IdentifierType.MASTER.name();
            }
            case NOT_MASTER -> {
                if (principal.facilityId() == null) {
                    throw new ConflictException("NO_FACILITY_SELECTED",
                            "An MRN belongs to one facility. Choose the facility you are working at first.");
                }
                found = identifiers.findAtFacility(principal.organizationId(), principal.facilityId(),
                                IdentifierType.MRN, value)
                        .orElseThrow(PatientCardService::unknownNumber);
                matched = IdentifierType.MRN.name();
            }
            default -> throw invalid();
        }

        UUID mergedFrom = null;
        Patient current = found;
        for (int hops = 0; current.getStatus() == PatientStatus.MERGED; hops++) {
            if (hops == LONGEST_MERGE_CHAIN || current.getMergedIntoId() == null) {
                throw new ConflictException("MERGE_CHAIN_BROKEN",
                        "This card belongs to a merged record that cannot be followed. Ask medical records.");
            }
            mergedFrom = found.getId();
            UUID next = current.getMergedIntoId();
            current = patients.findByIdAndOrganizationId(next, principal.organizationId())
                    .orElseThrow(PatientCardService::notFound);
        }
        requireAccess(current);
        return new LookupResponse(current.getId(), matched, mergedFrom, PatientResponse.from(current));
    }

    /** The MRN of the facility printing the card, else the one from the patient's home facility, else the oldest. */
    private static Optional<PatientIdentifier> mrnFor(Patient patient, UUID facility) {
        List<PatientIdentifier> mrns = patient.getIdentifiers().stream()
                .filter(i -> i.getIdentifierType() == IdentifierType.MRN)
                .sorted(Comparator.comparing(PatientIdentifier::getCreatedAt,
                        Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();
        return mrns.stream().filter(i -> facility.equals(i.getFacilityId())).findFirst()
                .or(() -> mrns.stream().filter(i -> i.getFacilityId() != null
                        && i.getFacilityId().equals(patient.getPrimaryFacilityId())).findFirst())
                .or(() -> mrns.stream().findFirst());
    }

    private static Optional<String> identifier(Patient patient, IdentifierType type, UUID facility) {
        return patient.getIdentifiers().stream()
                .filter(i -> i.getIdentifierType() == type)
                .filter(i -> facility == null ? i.getFacilityId() == null : facility.equals(i.getFacilityId()))
                .map(PatientIdentifier::getIdentifierValue)
                .findFirst();
    }

    /** Same rule as reading the record: a patient registered at another branch needs that branch, or break glass. */
    private static void requireAccess(Patient patient) {
        if (patient.getPrimaryFacilityId() != null && !TenantContext.canAccessFacility(patient.getPrimaryFacilityId())) {
            throw new AccessDeniedDomainException(
                    "This record belongs to another branch. Ask for cross branch access or use break glass.");
        }
    }

    private static NotFoundException notFound() {
        return new NotFoundException("PATIENT_NOT_FOUND", "No patient with that identifier.");
    }

    private static NotFoundException unknownNumber() {
        return new NotFoundException("CARD_NUMBER_NOT_FOUND", "No patient has that card number here.");
    }

    private static DomainException invalid() {
        return new DomainException("CARD_NUMBER_INVALID",
                "That is not a valid card number. Check it, scan again, or search by name.", HttpStatus.BAD_REQUEST);
    }
}
