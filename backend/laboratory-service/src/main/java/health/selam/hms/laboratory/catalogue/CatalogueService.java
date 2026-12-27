package health.selam.hms.laboratory.catalogue;

import health.selam.hms.common.audit.Audited;
import health.selam.hms.common.error.ConflictException;
import health.selam.hms.common.error.DomainException;
import health.selam.hms.common.error.NotFoundException;
import health.selam.hms.common.outbox.OutboxRecorder;
import health.selam.hms.common.tenant.TenantContext;
import health.selam.hms.laboratory.LabRules;
import health.selam.hms.laboratory.catalogue.CatalogueDtos.AnalyteRequest;
import health.selam.hms.laboratory.catalogue.CatalogueDtos.RangeRequest;
import health.selam.hms.laboratory.catalogue.CatalogueDtos.TestRequest;
import health.selam.hms.laboratory.catalogue.CatalogueDtos.TestView;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The organisation's laboratory test catalogue, kept by its pathologists. A
 * test's ranges are the laboratory's own, entered here; this service ships
 * none. Every change goes out as LabTestChanged, so the clinical service can
 * refuse an order for a test the laboratory does not offer.
 */
@Service
public class CatalogueService {

    public static final String AGGREGATE = "lab-test";

    private final CatalogueStore store;
    private final OutboxRecorder outbox;
    private final Clock clock;

    public CatalogueService(CatalogueStore store, OutboxRecorder outbox, Clock clock) {
        this.store = store;
        this.outbox = outbox;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<TestView> list(boolean activeOnly) {
        return store.all(TenantContext.require().organizationId(), activeOnly);
    }

    @Transactional(readOnly = true)
    public TestView get(UUID id) {
        return store.find(TenantContext.require().organizationId(), id).orElseThrow(CatalogueService::notFound);
    }

    @Transactional
    @Audited(action = "LAB_TEST_CREATE", resourceType = "lab_test")
    public TestView create(TestRequest r) {
        TenantContext.Principal p = TenantContext.require();
        check(r);
        UUID id = UUID.randomUUID();
        if (!store.insert(id, p.organizationId(), r, p.userId(), now())) {
            throw new ConflictException("LAB_TEST_CODE_TAKEN", "There is already a test with the code " + r.code() + ".");
        }
        return published(p, id);
    }

    @Transactional
    @Audited(action = "LAB_TEST_CHANGE", resourceType = "lab_test")
    public TestView update(UUID id, TestRequest r) {
        TenantContext.Principal p = TenantContext.require();
        TestView current = store.find(p.organizationId(), id).orElseThrow(CatalogueService::notFound);
        if (!current.code().equals(r.code())) {
            throw invalid("LAB_TEST_CODE_FIXED", "A test keeps its code, because orders refer to it. "
                    + "Make a new test, and set this one inactive.");
        }
        if (r.version() == null) {
            throw invalid("VERSION_REQUIRED", "Send the version of the test you changed.");
        }
        check(r);
        if (!store.update(id, p.organizationId(), r, r.version(), p.userId(), now())) {
            throw new ConflictException("LAB_TEST_CHANGED", "Someone changed this test after you opened it. "
                    + "Reload it and make your change again.");
        }
        return published(p, id);
    }

    private TestView published(TenantContext.Principal p, UUID id) {
        TestView t = store.find(p.organizationId(), id).orElseThrow();
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("testId", t.id().toString());
        event.put("organizationId", p.organizationId().toString());
        event.put("code", t.code());
        event.put("name", t.name());
        event.put("specimenType", t.specimenType());
        event.put("active", t.active());
        event.put("version", t.version());
        outbox.record(AGGREGATE, t.id(), "LabTestChanged", 1, event, p.organizationId(), null);
        return t;
    }

    /** What the bean constraints cannot see: duplicates, ranges that contradict themselves or each other. */
    static void check(TestRequest r) {
        loinc(r.loincCode(), r.name());
        Set<String> codes = new HashSet<>();
        for (AnalyteRequest a : r.analytes()) {
            if (!codes.add(a.code())) {
                throw invalid("ANALYTE_DUPLICATE", "The analyte code " + a.code() + " appears twice.");
            }
            loinc(a.loincCode(), a.name());
            List<RangeRequest> ranges = a.ranges() == null ? List.of() : a.ranges();
            if ("TEXT".equals(a.resultType()) && !ranges.isEmpty()) {
                throw invalid("RANGE_ON_TEXT", a.name() + " is a text result and cannot have numeric ranges.");
            }
            List<LabRules.Range> seen = new ArrayList<>();
            for (RangeRequest x : ranges) {
                if (x.low() == null && x.high() == null && x.criticalLow() == null && x.criticalHigh() == null) {
                    throw invalid("RANGE_EMPTY", "A range for " + a.name() + " has no limits.");
                }
                if (x.ageFromYears() != null && x.ageToYears() != null && x.ageFromYears() >= x.ageToYears()) {
                    throw invalid("RANGE_AGES", "A range for " + a.name() + " ends before it starts.");
                }
                if (!ordered(x.criticalLow(), x.low(), x.high(), x.criticalHigh())) {
                    throw invalid("RANGE_ORDER", "For " + a.name() + ", the limits must rise: critical low, low, "
                            + "high, critical high.");
                }
                LabRules.Range range = new LabRules.Range(x.sex(), x.ageFromYears(), x.ageToYears(), x.low(), x.high(),
                        x.criticalLow(), x.criticalHigh());
                for (LabRules.Range other : seen) {
                    if (LabRules.overlap(range, other)) {
                        throw invalid("RANGES_OVERLAP", "Two ranges for " + a.name() + " cover the same patients ("
                                + range.label() + " and " + other.label() + "). Make the ages meet without overlapping.");
                    }
                }
                seen.add(range);
            }
        }
    }

    /** A LOINC code ends in a check digit, so one typed wrongly is caught. That it is the right code is a person's call. */
    private static void loinc(String code, String name) {
        if (code != null && !code.isBlank() && !LabRules.loinc(code.strip())) {
            throw invalid("LOINC_MISTYPED", "The LOINC code for " + name + " is not a valid one: " + code.strip()
                    + ". Its last digit does not check.");
        }
    }

    private static boolean ordered(BigDecimal... values) {
        BigDecimal last = null;
        for (BigDecimal v : values) {
            if (v == null) {
                continue;
            }
            if (last != null && v.compareTo(last) <= 0) {
                return false;
            }
            last = v;
        }
        return true;
    }

    private Instant now() {
        return Instant.now(clock).truncatedTo(ChronoUnit.MICROS);
    }

    private static NotFoundException notFound() {
        return new NotFoundException("LAB_TEST_NOT_FOUND", "No laboratory test with that identifier.");
    }

    private static DomainException invalid(String code, String message) {
        return new DomainException(code, message, HttpStatus.BAD_REQUEST);
    }
}
