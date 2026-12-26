package health.selam.hms.radiology;

import java.util.Locale;
import java.util.Set;

/** Rules that do not need the database. */
public final class RadiologyRules {

    /** DICOM modality codes the catalogue accepts. */
    public static final Set<String> MODALITIES = Set.of("CT", "MR", "DX", "CR", "US", "MG", "XA", "NM", "PT", "RF");

    /** DICOM's Accession Number is a short string (SH): at most 16 characters. */
    public static final int ACCESSION_MAX = 16;

    private RadiologyRules() {
    }

    /**
     * The accession number for the n-th exam scheduled at a facility in a year:
     * up to six letters and digits of the facility code, the year's last two
     * digits, and the number in six digits, such as BOLE26000123. Kept within
     * DICOM's 16 characters, so a scanner does not cut it off.
     */
    public static String accession(String facilityCode, int year, int n) {
        if (n < 1 || n > 999_999) {
            throw new IllegalArgumentException("The facility has used every accession number for " + year + ".");
        }
        String prefix = facilityCode.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
        if (prefix.isEmpty()) {
            throw new IllegalArgumentException("The facility code has no letters or digits: " + facilityCode);
        }
        prefix = prefix.substring(0, Math.min(6, prefix.length()));
        String number = prefix + String.format(Locale.ROOT, "%02d%06d", Math.floorMod(year, 100), n);
        if (number.length() > ACCESSION_MAX) {
            throw new IllegalStateException(number);
        }
        return number;
    }

    /** What the doctor needs to read once the report is signed. */
    public static boolean reportable(String status) {
        return status.equals("COMPLETED") || status.equals("REPORTED");
    }
}
