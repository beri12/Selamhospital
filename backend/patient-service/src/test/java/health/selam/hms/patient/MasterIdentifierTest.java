package health.selam.hms.patient;

import static org.assertj.core.api.Assertions.assertThat;

import health.selam.hms.patient.domain.MasterIdentifier;
import health.selam.hms.patient.domain.MasterIdentifier.Kind;
import java.util.HashSet;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;

class MasterIdentifierTest {

    static final String ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ";

    @Test
    void generatedIdentifiersHaveTheCardFormatAndCheck() {
        for (int i = 0; i < 1000; i++) {
            String id = MasterIdentifier.generate();
            assertThat(id).matches("SLM-[0-9A-HJKMNP-TV-Z]{4}-[0-9A-HJKMNP-TV-Z]{4}-[0-9A-HJKMNP-TV-Z]");
            assertThat(MasterIdentifier.classify(id)).isEqualTo(Kind.CURRENT);
            assertThat(MasterIdentifier.classify(" " + id.toLowerCase() + "\n")).isEqualTo(Kind.CURRENT);
        }
    }

    @Test
    void everySingleCharacterErrorIsCaught() {
        Random random = new Random(7);
        for (int n = 0; n < 300; n++) {
            String id = MasterIdentifier.generate();
            char[] chars = id.toCharArray();
            for (int pos : new int[] {4, 5, 6, 7, 9, 10, 11, 12, 14}) {
                for (char replacement : "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ".toCharArray()) {
                    if (replacement == chars[pos]) {
                        continue;
                    }
                    char[] wrong = chars.clone();
                    wrong[pos] = replacement;
                    assertThat(MasterIdentifier.classify(new String(wrong)))
                            .as("%s misread as %s", id, new String(wrong)).isEqualTo(Kind.INVALID);
                }
            }
            assertThat(random).isNotNull();
        }
    }

    @Test
    void everyAdjacentSwapIsCaught() {
        for (int n = 0; n < 2000; n++) {
            String id = MasterIdentifier.generate();
            String compact = id.substring(4, 8) + id.substring(9, 13) + id.charAt(14);
            for (int i = 0; i + 1 < compact.length(); i++) {
                if (compact.charAt(i) == compact.charAt(i + 1)) {
                    continue;
                }
                char[] c = compact.toCharArray();
                char t = c[i];
                c[i] = c[i + 1];
                c[i + 1] = t;
                String s = new String(c);
                String swapped = "SLM-" + s.substring(0, 4) + "-" + s.substring(4, 8) + "-" + s.charAt(8);
                assertThat(MasterIdentifier.classify(swapped)).as("%s swapped to %s", id, swapped)
                        .isEqualTo(Kind.INVALID);
            }
        }
    }

    @Test
    void identifiersAlreadyPrintedStillResolve() {
        assertThat(MasterIdentifier.classify("SLM-1A2B3C4D")).isEqualTo(Kind.LEGACY);
        assertThat(MasterIdentifier.classify("slm-1a2b3c4d")).isEqualTo(Kind.LEGACY);
        assertThat(MasterIdentifier.classify("MRN-000012")).isEqualTo(Kind.NOT_MASTER);
        assertThat(MasterIdentifier.classify("SLM-12")).isEqualTo(Kind.INVALID);
        assertThat(MasterIdentifier.valid("SLM-12")).isEmpty();
    }

    @Test
    void identifiersSpreadAcrossTheSpace() {
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < 20000; i++) {
            seen.add(MasterIdentifier.generate());
        }
        // 32^8 values: twenty thousand draws should essentially never repeat.
        assertThat(seen).hasSizeGreaterThan(19995);
        assertThat(ALPHABET).hasSize(32);
    }
}
