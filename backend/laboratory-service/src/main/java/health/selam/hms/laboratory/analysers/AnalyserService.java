package health.selam.hms.laboratory.analysers;

import health.selam.hms.common.audit.Audited;
import health.selam.hms.common.error.ConflictException;
import health.selam.hms.common.error.DomainException;
import health.selam.hms.common.error.NotFoundException;
import health.selam.hms.common.facility.FacilityReferences;
import health.selam.hms.common.patient.PatientDirectory;
import health.selam.hms.common.tenant.TenantContext;
import health.selam.hms.common.tenant.Workplace;
import health.selam.hms.laboratory.analysers.AnalyserDtos.AnalyserRequest;
import health.selam.hms.laboratory.analysers.AnalyserDtos.AnalyserView;
import health.selam.hms.laboratory.analysers.AnalyserDtos.CodeRequest;
import health.selam.hms.laboratory.analysers.AnalyserDtos.OrderReadings;
import health.selam.hms.laboratory.analysers.AnalyserDtos.ReadingView;
import health.selam.hms.laboratory.analysers.AnalyserDtos.RunView;
import health.selam.hms.laboratory.analysers.AnalyserRules.Usable;
import health.selam.hms.laboratory.analysers.AnalyserStore.MappedCode;
import health.selam.hms.laboratory.analysers.AnalyserStore.StoredReading;
import health.selam.hms.laboratory.catalogue.CatalogueDtos.AnalyteView;
import health.selam.hms.laboratory.catalogue.CatalogueDtos.TestView;
import health.selam.hms.laboratory.catalogue.CatalogueStore;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The facility's analysers, what they have sent, and which of it can stand as a result. */
@Service
public class AnalyserService {

    private static final Duration RECENT = Duration.ofDays(7);
    private static final int LIST_LIMIT = 100;

    private final AnalyserStore store;
    private final CatalogueStore catalogue;
    private final PatientDirectory patients;
    private final FacilityReferences facilities;
    private final Clock clock;

    public AnalyserService(AnalyserStore store, CatalogueStore catalogue, PatientDirectory patients,
                           FacilityReferences facilities, Clock clock) {
        this.store = store;
        this.catalogue = catalogue;
        this.patients = patients;
        this.facilities = facilities;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<AnalyserView> list() {
        TenantContext.Principal p = Workplace.require();
        return store.all(p.organizationId(), p.facilityId());
    }

    @Transactional
    @Audited(action = "LAB_ANALYSER_CREATE", resourceType = "lab_analyser")
    public AnalyserView create(AnalyserRequest r) {
        TenantContext.Principal p = Workplace.require();
        facilities.requireOpen(p.organizationId(), p.facilityId(), "Analysers cannot be added there.");
        List<MappedCode> codes = check(p, r);
        UUID id = UUID.randomUUID();
        if (!store.insert(id, p.organizationId(), p.facilityId(), r, p.userId(), now())) {
            throw senderTaken(r);
        }
        store.replaceCodes(id, p.organizationId(), codes);
        return find(p, id);
    }

    @Transactional
    @Audited(action = "LAB_ANALYSER_CHANGE", resourceType = "lab_analyser")
    public AnalyserView update(UUID id, AnalyserRequest r) {
        TenantContext.Principal p = Workplace.require();
        find(p, id);
        if (r.version() == null) {
            throw invalid("VERSION_REQUIRED", "Send the version of the analyser you changed.");
        }
        List<MappedCode> codes = check(p, r);
        if (store.senderTaken(id, r.protocol(), r.sender().strip(), r.address())) {
            throw senderTaken(r);
        }
        if (!store.update(id, p.organizationId(), p.facilityId(), r, p.userId(), now())) {
            throw new ConflictException("LAB_ANALYSER_CHANGED", "Someone changed this analyser after you opened it. "
                    + "Reload it and make your change again.");
        }
        store.replaceCodes(id, p.organizationId(), codes);
        return find(p, id);
    }

    /** The last seven days of messages, or only those whose specimen could not be used. */
    @Transactional(readOnly = true)
    @Audited(action = "LAB_ANALYSER_RUNS_READ", resourceType = "lab_analyser")
    public List<RunView> runs(boolean unmatchedOnly) {
        TenantContext.Principal p = Workplace.require();
        return store.runs(p.organizationId(), p.facilityId(), unmatchedOnly, now().minus(RECENT), LIST_LIMIT);
    }

    /**
     * The newest reading for each analyte of the order's test. A newer reading
     * that cannot be used is shown with its problem, never passed over for an
     * older one. The caller has already checked the order and the patient.
     */
    @Transactional(readOnly = true)
    public OrderReadings forOrder(UUID orderId, UUID patientId, UUID facilityId, TestView test) {
        List<StoredReading> stored = store.forOrder(orderId);
        if (stored.isEmpty()) {
            return new OrderReadings(List.of(), List.of());
        }
        Map<UUID, List<MappedCode>> codes = store.codesFor(test.id());
        String mrn = stored.stream().anyMatch(s -> s.patientIds() != null)
                ? patients.visibleMrn(patientId, facilityId).orElse(null) : null;
        List<ReadingView> out = new ArrayList<>();
        for (AnalyteView a : test.analytes()) {
            List<StoredReading> mine = stored.stream().filter(s -> mapped(codes, s, a.code()) != null).toList();
            if (mine.isEmpty()) {
                continue;
            }
            StoredReading latest = mine.get(0);
            boolean twice = mine.stream().filter(s -> s.runId().equals(latest.runId())).count() > 1;
            Usable u;
            if (latest.patientIds() != null && !Set.of(latest.patientIds().split("\n")).contains(mrn == null ? "" : mrn)) {
                u = Usable.not("The analyser gave another patient's record number for this specimen.");
            } else if (twice) {
                u = Usable.not("The analyser sent this value more than once in one message.");
            } else {
                u = AnalyserRules.check(latest.value(), latest.unit(), latest.isFinal(), a,
                        mapped(codes, latest, a.code()).unit());
            }
            out.add(new ReadingView(latest.id(), a.code(), latest.analyserName(), latest.value(), latest.unit(),
                    latest.flags(), latest.receivedAt(), latest.analysedAt(), u.number(), u.text(), u.problem()));
        }
        Set<String> unmapped = new LinkedHashSet<>();
        for (StoredReading s : stored) {
            if (codes.getOrDefault(s.equipmentId(), List.of()).stream().noneMatch(c -> c.code().equals(s.code()))) {
                unmapped.add(s.code());
            }
        }
        return new OrderReadings(out, List.copyOf(unmapped));
    }

    private static MappedCode mapped(Map<UUID, List<MappedCode>> codes, StoredReading s, String analyteCode) {
        return codes.getOrDefault(s.equipmentId(), List.of()).stream()
                .filter(c -> c.code().equals(s.code()) && c.analyteCode().equals(analyteCode)).findFirst().orElse(null);
    }

    private List<MappedCode> check(TenantContext.Principal p, AnalyserRequest r) {
        List<MappedCode> out = new ArrayList<>();
        Set<String> seenCodes = new HashSet<>();
        Set<String> seenAnalytes = new HashSet<>();
        for (CodeRequest c : r.codes()) {
            TestView t = catalogue.byCode(p.organizationId(), c.testCode()).orElseThrow(() -> invalid(
                    "LAB_TEST_NOT_FOUND", "The laboratory has no test with the code " + c.testCode() + "."));
            if (t.analytes().stream().noneMatch(a -> a.code().equals(c.analyteCode()))) {
                throw invalid("ANALYTE_UNKNOWN", t.name() + " does not measure " + c.analyteCode() + ".");
            }
            String code = c.code().strip();
            if (!seenCodes.add(t.id() + "\n" + code) || !seenAnalytes.add(t.id() + "\n" + c.analyteCode())) {
                throw invalid("ANALYSER_CODE_DUPLICATE", "In " + t.name() + ", the analyser's code " + code + " or "
                        + c.analyteCode() + " is listed twice. Each code stands for one thing.");
            }
            out.add(new MappedCode(code, t.id(), c.analyteCode(),
                    c.unit() == null || c.unit().isBlank() ? null : c.unit().strip()));
        }
        return out;
    }

    private AnalyserView find(TenantContext.Principal p, UUID id) {
        return store.all(p.organizationId(), p.facilityId()).stream().filter(a -> a.id().equals(id)).findFirst()
                .orElseThrow(() -> new NotFoundException("LAB_ANALYSER_NOT_FOUND",
                        "No analyser with that identifier here."));
    }

    private Instant now() {
        return Instant.now(clock).truncatedTo(ChronoUnit.MICROS);
    }

    private static ConflictException senderTaken(AnalyserRequest r) {
        return new ConflictException("ANALYSER_SENDER_TAKEN", "An analyser is already registered as " + r.sender()
                + (r.address() == null ? "" : " at " + r.address()) + ". Give one of them its own address.");
    }

    private static DomainException invalid(String code, String message) {
        return new DomainException(code, message, HttpStatus.BAD_REQUEST);
    }
}
