package health.selam.hms.pharmacy.formulary;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.UUID;

/** The formulary: the medicines that can be prescribed and stocked. */
public final class FormularyDtos {

    /**
     * A medicine. {@code drugClass}, such as PENICILLIN, is what the clinical
     * service's allergy check compares with the patient's recorded allergies.
     * When changing one, {@code version} is the version the change was made from.
     */
    public record MedicineRequest(
            @NotBlank @Pattern(regexp = "[A-Z0-9][A-Z0-9_-]{0,59}") String code,
            @NotBlank @Size(max = 255) String genericName,
            @Size(max = 255) String brandName,
            @NotBlank @Size(max = 80) String strength,
            @NotBlank @Size(max = 80) String dosageForm,
            @NotBlank @Size(max = 40) String unitOfIssue,
            @Pattern(regexp = "[A-Z][A-Z_]{0,79}") String drugClass,
            boolean controlled,
            boolean active,
            Long version) {}

    public record MedicineView(UUID id, String code, String genericName, String brandName, String strength,
                               String dosageForm, String unitOfIssue, String drugClass, boolean controlled,
                               boolean active, long version) {

        /** "Amoxicillin 500 mg capsule". */
        public String displayName() {
            return genericName + " " + strength + " " + dosageForm.toLowerCase();
        }
    }

    private FormularyDtos() {}
}
