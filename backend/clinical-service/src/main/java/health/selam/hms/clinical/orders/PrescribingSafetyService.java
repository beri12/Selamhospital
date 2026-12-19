package health.selam.hms.clinical.orders;

import health.selam.hms.clinical.domain.Allergy;
import health.selam.hms.clinical.repository.AllergyRepository;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * The check that stands between a doctor and a harmful prescription. It is
 * deliberately conservative. A block can be overridden, but only with a written
 * reason that is stored on the order and sent to the audit trail.
 */
@Service
public class PrescribingSafetyService {

    /** Used only when the formulary gives no class for a medicine. */
    private static final Map<String, String> DRUG_CLASS = Map.ofEntries(
            Map.entry("AMOXICILLIN", "PENICILLIN"),
            Map.entry("AMPICILLIN", "PENICILLIN"),
            Map.entry("BENZYLPENICILLIN", "PENICILLIN"),
            Map.entry("CLOXACILLIN", "PENICILLIN"),
            Map.entry("CEFTRIAXONE", "CEPHALOSPORIN"),
            Map.entry("CEFAZOLIN", "CEPHALOSPORIN"),
            Map.entry("AZITHROMYCIN", "MACROLIDE"),
            Map.entry("ERYTHROMYCIN", "MACROLIDE"),
            Map.entry("COTRIMOXAZOLE", "SULFONAMIDE"),
            Map.entry("IBUPROFEN", "NSAID"),
            Map.entry("DICLOFENAC", "NSAID"),
            Map.entry("ASPIRIN", "SALICYLATE"));

    /** Classes that share enough structure for a cross reaction to be worth a warning. */
    private static final Map<String, Set<String>> CROSS_REACTIVE = Map.of(
            "PENICILLIN", Set.of("CEPHALOSPORIN"),
            "CEPHALOSPORIN", Set.of("PENICILLIN"));

    private final AllergyRepository allergies;

    public PrescribingSafetyService(AllergyRepository allergies) {
        this.allergies = allergies;
    }

    public record SafetyVerdict(boolean blocked, String code, String message, List<String> alternatives) {

        public static SafetyVerdict clear() {
            return new SafetyVerdict(false, null, null, List.of());
        }
    }

    public SafetyVerdict check(UUID patientId, UUID organizationId, String drugName) {
        return check(patientId, organizationId, drugName, null);
    }

    /** {@code formularyClass} is the class the pharmacy's formulary gives the medicine, if any. */
    public SafetyVerdict check(UUID patientId, UUID organizationId, String drugName, String formularyClass) {
        String normalised = drugName == null ? "" : drugName.toUpperCase(Locale.ENGLISH).trim();
        String drugClass = formularyClass != null && !formularyClass.isBlank()
                ? formularyClass.toUpperCase(Locale.ENGLISH)
                : DRUG_CLASS.get(firstWord(normalised));
        if (drugClass == null) {
            return SafetyVerdict.clear();
        }

        List<Allergy> active = allergies.findByPatientIdAndOrganizationIdAndActiveTrue(patientId, organizationId);

        Optional<Allergy> direct = active.stream()
                .filter(a -> drugClass.equalsIgnoreCase(a.getSubstanceClass()))
                .findFirst();
        if (direct.isPresent()) {
            Allergy allergy = direct.get();
            String message = "%s belongs to the %s class. This patient has a recorded %s to %s."
                    .formatted(drugName, drugClass.toLowerCase(Locale.ENGLISH),
                            allergy.getSeverity().toLowerCase(Locale.ENGLISH), allergy.getSubstance());
            return new SafetyVerdict(allergy.blocksPrescribing(), "ALLERGY_MATCH", message, alternativesFor(drugClass));
        }

        Optional<Allergy> crossReactive = active.stream()
                .filter(a -> CROSS_REACTIVE.getOrDefault(a.getSubstanceClass(), Set.of()).contains(drugClass))
                .findFirst();
        if (crossReactive.isPresent()) {
            String message = "%s may cross react with the recorded allergy to %s. Review before prescribing."
                    .formatted(drugName, crossReactive.get().getSubstance());
            return new SafetyVerdict(false, "CROSS_REACTION_WARNING", message, alternativesFor(drugClass));
        }

        return SafetyVerdict.clear();
    }

    private List<String> alternativesFor(String drugClass) {
        return switch (drugClass) {
            case "PENICILLIN", "CEPHALOSPORIN" -> List.of("Azithromycin", "Doxycycline", "Ciprofloxacin");
            case "NSAID" -> List.of("Paracetamol");
            default -> List.of();
        };
    }

    private String firstWord(String value) {
        int space = value.indexOf(' ');
        return space < 0 ? value : value.substring(0, space);
    }
}
