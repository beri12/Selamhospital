package health.selam.hms.laboratory.catalogue;

import health.selam.hms.common.error.NotFoundException;
import health.selam.hms.common.tenant.TenantContext;
import health.selam.hms.laboratory.catalogue.CatalogueDtos.AnalyteRequest;
import health.selam.hms.laboratory.catalogue.CatalogueDtos.StarterTest;
import health.selam.hms.laboratory.catalogue.CatalogueDtos.TestRequest;
import health.selam.hms.laboratory.catalogue.CatalogueDtos.TestView;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Common tests a laboratory can copy into its own catalogue instead of typing
 * them. A copy is not offered to doctors until the laboratory has reviewed it,
 * and has no ranges and no LOINC codes: those are the laboratory's to enter.
 */
@Service
public class StarterCatalogue {

    private final CatalogueStore store;
    private final CatalogueService catalogue;
    private final Map<String, TestRequest> tests = read();

    public StarterCatalogue(CatalogueStore store, CatalogueService catalogue) {
        this.store = store;
        this.catalogue = catalogue;
    }

    @Transactional(readOnly = true)
    public List<StarterTest> list() {
        Set<String> listed = listed();
        return tests.values().stream().map(t -> new StarterTest(t.code(), t.name(), t.department(), t.specimenType(),
                listed.contains(t.code()))).toList();
    }

    /** Copies the named tests. One the catalogue already has is left as it is. */
    @Transactional
    public List<TestView> add(List<String> codes) {
        Set<String> listed = listed();
        List<TestView> added = new ArrayList<>();
        for (String code : codes.stream().distinct().toList()) {
            TestRequest t = tests.get(code);
            if (t == null) {
                throw new NotFoundException("STARTER_TEST_NOT_FOUND", "The starter list has no test " + code + ".");
            }
            if (!listed.contains(code)) {
                added.add(catalogue.create(t));
            }
        }
        return added;
    }

    private Set<String> listed() {
        return store.codes(TenantContext.require().organizationId());
    }

    static Map<String, TestRequest> read() {
        Map<String, TestRequest> tests = new LinkedHashMap<>();
        try (BufferedReader in = new BufferedReader(new InputStreamReader(
                new ClassPathResource("catalogue/starter-tests.psv").getInputStream(), StandardCharsets.UTF_8))) {
            for (String line : in.lines().filter(l -> !l.isBlank() && !l.startsWith("#")).toList()) {
                String[] f = Arrays.stream(line.split("\\|", -1)).map(String::strip).toArray(String[]::new);
                if (f.length != 10) {
                    throw new IllegalStateException("The starter list has a line with " + f.length + " fields: " + line);
                }
                List<String> synonyms = f[6].isEmpty() ? List.of() : List.of(f[6].split(";"));
                TestRequest t = new TestRequest(f[0], f[1], f[3], f[2], Integer.valueOf(f[5]), false,
                        analytes(f[0], f[1], f[7]), null, f[9], f[4], f[8], null, null, synonyms);
                CatalogueService.check(t);
                if (tests.put(t.code(), t) != null) {
                    throw new IllegalStateException("The starter list has " + t.code() + " twice");
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return tests;
    }

    private static List<AnalyteRequest> analytes(String code, String name, String field) {
        String measures = field.startsWith("=")
                ? code + "~" + name + (field.length() > 1 ? "~" + field.substring(1) : "") : field;
        return Arrays.stream(measures.split(";")).map(m -> {
            String[] a = m.split("~", -1);
            return a.length == 2 ? new AnalyteRequest(a[0], a[1], "TEXT", null, null, List.of())
                    : new AnalyteRequest(a[0], a[1], "NUMERIC", a[2].isEmpty() ? null : a[2], Integer.valueOf(a[3]),
                            List.of());
        }).collect(Collectors.toList());
    }
}
