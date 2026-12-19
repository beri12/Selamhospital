package health.selam.hms.patient.service;

import health.selam.hms.patient.domain.IdentifierType;
import health.selam.hms.patient.domain.Patient;
import health.selam.hms.patient.dto.DuplicateCandidate;
import health.selam.hms.patient.dto.RegisterPatientRequest;
import health.selam.hms.patient.repository.PatientRepository;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Deterministic scoring. It is intentionally simple and explainable, because a
 * receptionist has to be able to say why two records were offered as a match.
 * Probabilistic matching can replace the scoring without changing the contract.
 */
@Service
public class DuplicateDetectionService {

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd MMM yyyy", Locale.ENGLISH);

    private final PatientRepository repository;

    public DuplicateDetectionService(PatientRepository repository) {
        this.repository = repository;
    }

    public List<DuplicateCandidate> findCandidates(UUID organizationId, RegisterPatientRequest request) {
        List<Patient> possible = repository.findPossibleDuplicates(
                organizationId,
                normalisePhone(request.phone()),
                blankToNull(request.nationalIdentifier()),
                request.dateOfBirth(),
                request.lastName());

        return possible.stream()
                .map(p -> new DuplicateCandidate(p.getId(), p.fullName(), mrnOf(p), describe(p), score(p, request)))
                .filter(c -> c.scorePercent() >= 50)
                .sorted(Comparator.comparingInt(DuplicateCandidate::scorePercent).reversed())
                .limit(5)
                .toList();
    }

    private int score(Patient patient, RegisterPatientRequest request) {
        int score = 0;
        if (equalsIgnoreCase(patient.getLastName(), request.lastName())) {
            score += 20;
        }
        if (equalsIgnoreCase(patient.getFirstName(), request.firstName())) {
            score += 20;
        }
        if (patient.getDateOfBirth() != null && patient.getDateOfBirth().equals(request.dateOfBirth())) {
            score += 25;
        }
        String phone = normalisePhone(request.phone());
        if (phone != null && phone.equals(normalisePhone(patient.getPhone()))) {
            score += 20;
        }
        String nationalId = blankToNull(request.nationalIdentifier());
        if (nationalId != null && nationalId.equals(patient.getNationalIdentifier())) {
            score += 35;
        }
        return Math.min(score, 100);
    }

    private String describe(Patient p) {
        String dob = p.getDateOfBirth() == null ? "date of birth not recorded" : "born " + DATE.format(p.getDateOfBirth());
        return dob + ", registered " + DATE.format(p.getCreatedAt().atZone(java.time.ZoneId.of("Africa/Addis_Ababa")).toLocalDate());
    }

    private String mrnOf(Patient p) {
        return p.getIdentifiers().stream()
                .filter(i -> i.getIdentifierType() == IdentifierType.MRN)
                .map(i -> i.getIdentifierValue())
                .findFirst()
                .orElse("No MRN");
    }

    private static boolean equalsIgnoreCase(String a, String b) {
        return a != null && b != null && a.equalsIgnoreCase(b);
    }

    /** Ethiopian numbers are written with and without the country code, so compare the last nine digits. */
    static String normalisePhone(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String digits = raw.replaceAll("[^0-9]", "");
        return digits.length() <= 9 ? digits : digits.substring(digits.length() - 9);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
