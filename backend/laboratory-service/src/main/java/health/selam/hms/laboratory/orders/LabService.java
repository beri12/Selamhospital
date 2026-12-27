package health.selam.hms.laboratory.orders;

import health.selam.hms.common.audit.Audited;
import health.selam.hms.common.error.AccessDeniedDomainException;
import health.selam.hms.common.error.ConflictException;
import health.selam.hms.common.error.DomainException;
import health.selam.hms.common.error.NotFoundException;
import health.selam.hms.common.facility.FacilityReference;
import health.selam.hms.common.facility.FacilityReferences;
import health.selam.hms.common.outbox.OutboxRecorder;
import health.selam.hms.common.patient.PatientDirectory;
import health.selam.hms.common.patient.PatientDirectory.PatientFacts;
import health.selam.hms.common.tenant.TenantContext;
import health.selam.hms.common.tenant.Workplace;
import health.selam.hms.laboratory.LabRules;
import health.selam.hms.laboratory.analysers.AnalyserDtos.OrderReadings;
import health.selam.hms.laboratory.analysers.AnalyserDtos.ReadingView;
import health.selam.hms.laboratory.analysers.AnalyserService;
import health.selam.hms.laboratory.analysers.AnalyserStore;
import health.selam.hms.laboratory.catalogue.CatalogueDtos.AnalyteView;
import health.selam.hms.laboratory.catalogue.CatalogueDtos.TestView;
import health.selam.hms.laboratory.catalogue.CatalogueStore;
import health.selam.hms.laboratory.catalogue.CatalogueStore.Collecting;
import health.selam.hms.laboratory.orders.LabDtos.CriticalCallRequest;
import health.selam.hms.laboratory.orders.LabDtos.EnterResultsRequest;
import health.selam.hms.laboratory.orders.LabDtos.IncomingOrder;
import health.selam.hms.laboratory.orders.LabDtos.OrderView;
import health.selam.hms.laboratory.orders.LabDtos.ResultValue;
import health.selam.hms.laboratory.orders.LabDtos.ResultView;
import health.selam.hms.laboratory.orders.LabDtos.ReviewRow;
import health.selam.hms.laboratory.orders.LabDtos.SampleView;
import health.selam.hms.laboratory.orders.LabDtos.WorklistRow;
import health.selam.hms.laboratory.orders.LabStore.OrderRow;
import health.selam.hms.laboratory.orders.LabStore.ResultRow;
import health.selam.hms.laboratory.orders.LabStore.SampleRow;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The laboratory's part of an order: the specimen is collected and labelled,
 * received at the bench, the results are entered and flagged against the
 * laboratory's own ranges, verified, and released to the doctor, who records
 * that they have seen them. A critical value is released only once someone
 * has been called and read it back, and only by a second person.
 */
@Service
public class LabService {

    public static final String AGGREGATE = "laboratory";
    private static final Logger log = LoggerFactory.getLogger(LabService.class);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyMMdd");
    private static final BigDecimal LARGEST = new BigDecimal("9999999999.9999");
    private static final int LIST_LIMIT = 200;

    private final LabStore store;
    private final CatalogueStore catalogue;
    private final AnalyserService analysers;
    private final AnalyserStore analyserStore;
    private final PatientDirectory patients;
    private final FacilityReferences facilities;
    private final OutboxRecorder outbox;
    private final Clock clock;

    public LabService(LabStore store, CatalogueStore catalogue, AnalyserService analysers,
                      AnalyserStore analyserStore, PatientDirectory patients, FacilityReferences facilities,
                      OutboxRecorder outbox, Clock clock) {
        this.store = store;
        this.catalogue = catalogue;
        this.analysers = analysers;
        this.analyserStore = analyserStore;
        this.patients = patients;
        this.facilities = facilities;
        this.outbox = outbox;
        this.clock = clock;
    }

    // Arrival from the clinical service: no one is signed in.

    /**
     * Makes the laboratory order for a clinical order. One the laboratory
     * cannot do is kept as REFUSED with the reason, so the doctor sees why.
     */
    @Transactional
    public void receive(IncomingOrder in) {
        Optional<TestView> test = catalogue.byCode(in.organizationId(), in.itemCode());
        boolean inserted;
        if (test.isEmpty()) {
            inserted = store.insertOrder(UUID.randomUUID(), in, null, in.itemCode(), in.itemCode(), null, "REFUSED",
                    "The laboratory has no test with the code " + in.itemCode() + ".");
        } else if (!test.get().active()) {
            TestView t = test.get();
            inserted = store.insertOrder(UUID.randomUUID(), in, t.id(), t.code(), t.name(), t.specimenType(),
                    "REFUSED", t.name() + " is not offered at present.");
        } else {
            TestView t = test.get();
            inserted = store.insertOrder(UUID.randomUUID(), in, t.id(), t.code(), t.name(), t.specimenType(),
                    "AWAITING_COLLECTION", null);
        }
        if (!inserted) {
            log.info("Clinical order {} has already arrived; the repeat is ignored", in.clinicalOrderId());
        }
    }

    // Reading

    @Transactional(readOnly = true)
    @Audited(action = "LAB_WORKLIST_READ", resourceType = "lab_order")
    public List<WorklistRow> worklist(String stage) {
        TenantContext.Principal p = Workplace.require();
        boolean allowed = switch (stage) {
            case "collect" -> has("lab.collect");
            case "receive", "enter" -> has("lab.process");
            case "verify" -> has("lab.verify");
            case "released" -> has("lab.process") || has("lab.verify");
            default -> throw new DomainException("UNKNOWN_STAGE",
                    "The stage is one of collect, receive, enter, verify or released.", HttpStatus.BAD_REQUEST);
        };
        if (!allowed) {
            throw new AccessDeniedDomainException("Your role does not work on this part of the laboratory list.");
        }
        Instant since = stage.equals("released") ? now().minus(Duration.ofDays(2)) : null;
        List<OrderRow> rows = store.worklist(p.organizationId(), p.facilityId(), stage, since, LIST_LIMIT);
        Map<UUID, List<SampleView>> samples = store.samples(rows.stream().map(OrderRow::id).toList());
        Map<UUID, List<ResultView>> results = stage.equals("verify")
                ? store.results(rows.stream().map(OrderRow::id).toList(), true) : Map.of();
        Set<UUID> sent = stage.equals("receive") || stage.equals("enter")
                ? analyserStore.ordersWithReadings(rows.stream().map(OrderRow::id).toList()) : Set.of();
        return rows.stream().map(o -> {
            String barcode = samples.getOrDefault(o.id(), List.of()).stream()
                    .filter(s -> !s.status().equals("REJECTED")).map(SampleView::barcode).findFirst().orElse(null);
            List<ResultView> pending = results.getOrDefault(o.id(), List.of()).stream()
                    .filter(r -> r.status().equals("ENTERED")).toList();
            boolean critical = pending.stream().anyMatch(r -> LabRules.critical(r.flag()));
            return new WorklistRow(o.id(), o.patientId(), o.encounterId(), o.testCode(), o.testName(),
                    o.specimenType(), o.priority(), o.status(), o.orderedAt(), o.orderingClinicianName(), barcode,
                    o.status().equals("RELEASED") && !pending.isEmpty(), critical, o.releasedAt(),
                    sent.contains(o.id()));
        }).toList();
    }

    @Transactional(readOnly = true)
    @Audited(action = "LAB_ORDER_READ", resourceType = "lab_order")
    public OrderView get(UUID id) {
        TenantContext.Principal p = Workplace.require();
        OrderRow o = store.find(p.organizationId(), p.facilityId(), id).orElseThrow(LabService::notFound);
        patients.requireVisible(o.patientId());
        return views(List.of(o)).get(0);
    }

    @Transactional(readOnly = true)
    @Audited(action = "LAB_ORDER_READ", resourceType = "lab_order")
    public List<OrderView> list(UUID encounterId, UUID patientId) {
        TenantContext.Principal p = Workplace.require();
        if ((encounterId == null) == (patientId == null)) {
            throw new DomainException("ONE_FILTER", "Ask for the orders of one consultation or of one patient.",
                    HttpStatus.BAD_REQUEST);
        }
        List<OrderRow> rows;
        if (patientId != null) {
            patients.requireVisible(patientId);
            rows = store.byPatient(p.organizationId(), p.facilityId(), patientId, LIST_LIMIT);
        } else {
            rows = store.byEncounter(p.organizationId(), p.facilityId(), encounterId);
            rows.stream().map(OrderRow::patientId).distinct().forEach(patients::requireVisible);
        }
        return views(rows);
    }

    @Transactional(readOnly = true)
    @Audited(action = "LAB_ORDER_READ", resourceType = "lab_order")
    public List<ReviewRow> toReview() {
        TenantContext.Principal p = Workplace.require();
        List<OrderRow> rows = store.toReview(p.organizationId(), p.facilityId(), p.userId(), LIST_LIMIT);
        Map<UUID, List<ResultView>> results = store.results(rows.stream().map(OrderRow::id).toList(), false);
        return rows.stream().map(o -> {
            List<String> flags = results.getOrDefault(o.id(), List.of()).stream().map(ResultView::flag).toList();
            return new ReviewRow(o.id(), o.patientId(), o.encounterId(), o.testName(), o.priority(), o.releasedAt(),
                    flags.stream().anyMatch(LabRules::critical),
                    flags.stream().anyMatch(f -> f != null && !f.equals("NORMAL")));
        }).toList();
    }

    /** What analysers sent for the order's current specimen, for the technician to accept or not. */
    @Transactional(readOnly = true)
    @Audited(action = "LAB_ANALYSER_READINGS_READ", resourceType = "lab_order")
    public OrderReadings analyserReadings(UUID id) {
        TenantContext.Principal p = Workplace.require();
        OrderRow o = store.find(p.organizationId(), p.facilityId(), id).orElseThrow(LabService::notFound);
        patients.requireVisible(o.patientId());
        if (o.testId() == null) {
            return new OrderReadings(List.of(), List.of());
        }
        return analysers.forOrder(o.id(), o.patientId(), o.facilityId(),
                catalogue.find(p.organizationId(), o.testId()).orElseThrow());
    }

    // Specimens

    @Transactional
    @Audited(action = "LAB_SPECIMEN_COLLECT", resourceType = "lab_order")
    public OrderView collect(UUID id) {
        TenantContext.Principal p = Workplace.require();
        OrderRow o = store.lock(p.organizationId(), p.facilityId(), id).orElseThrow(LabService::notFound);
        if (!o.status().equals("AWAITING_COLLECTION")) {
            throw new ConflictException("NOT_AWAITING_COLLECTION", o.status().equals("REFUSED")
                    ? "The laboratory cannot do this order: " + o.refusedReason()
                    : "A specimen has already been collected for this order.");
        }
        patients.requireActive(o.patientId());
        FacilityReference f = facilities.requireOpen(p.organizationId(), p.facilityId(),
                "Specimens cannot be collected there.");
        ZoneId zone = f.timeZone() == null ? ZoneOffset.UTC : ZoneId.of(f.timeZone());
        Instant at = now();
        LocalDate day = at.atZone(zone).toLocalDate();
        String barcode = LabRules.barcode(f.code(), DAY.format(day), store.nextBarcodeSequence(f.facilityId(), day));
        store.insertSample(UUID.randomUUID(), o, barcode, p.userId(), Workplace.signedInName(), at);
        store.setStatus(o.id(), "COLLECTED");
        return reread(p, id);
    }

    @Transactional
    @Audited(action = "LAB_SPECIMEN_RECEIVE", resourceType = "lab_order")
    public OrderView receiveSpecimen(String scanned) {
        TenantContext.Principal p = Workplace.require();
        String barcode = scanned.strip().toUpperCase();
        if (!LabRules.barcodeValid(barcode)) {
            throw new DomainException("BARCODE_MISTYPED", "That barcode's check digit does not match. "
                    + "Scan it again, or check the number on the label.", HttpStatus.BAD_REQUEST);
        }
        SampleRow found = store.sampleByBarcode(p.organizationId(), p.facilityId(), barcode)
                .orElseThrow(() -> new NotFoundException("SPECIMEN_NOT_FOUND",
                        "No specimen with that barcode was collected here."));
        OrderRow o = store.lock(p.organizationId(), p.facilityId(), found.orderId()).orElseThrow(LabService::notFound);
        SampleRow sample = store.currentSample(o.id()).filter(s -> s.id().equals(found.id()))
                .orElseThrow(() -> new ConflictException("SPECIMEN_REJECTED",
                        "This specimen was rejected. Use the specimen collected after it."));
        if (sample.status().equals("RECEIVED")) {
            throw new ConflictException("SPECIMEN_ALREADY_RECEIVED", "This specimen has already been received.");
        }
        store.receiveSample(sample.id(), p.userId(), Workplace.signedInName(), now());
        store.setStatus(o.id(), "RECEIVED");
        return reread(p, o.id());
    }

    /** The specimen cannot be used; the order goes back to be collected again. */
    @Transactional
    @Audited(action = "LAB_SPECIMEN_REJECT", resourceType = "lab_order")
    public OrderView rejectSpecimen(UUID id, String reason) {
        TenantContext.Principal p = Workplace.require();
        OrderRow o = store.lock(p.organizationId(), p.facilityId(), id).orElseThrow(LabService::notFound);
        if (!o.status().equals("COLLECTED") && !o.status().equals("RECEIVED")) {
            throw new ConflictException("NO_SPECIMEN_TO_REJECT", o.status().equals("RESULTED")
                    ? "Results have been entered from this specimen. Correct the results instead."
                    : "There is no specimen waiting on this order.");
        }
        SampleRow sample = store.currentSample(o.id()).orElseThrow();
        store.rejectSample(sample.id(), reason.strip(), p.userId(), now());
        store.setStatus(o.id(), "AWAITING_COLLECTION");
        return reread(p, id);
    }

    // Results

    @Transactional
    @Audited(action = "LAB_RESULT_ENTER", resourceType = "lab_order")
    public OrderView enter(UUID id, EnterResultsRequest r) {
        TenantContext.Principal p = Workplace.require();
        OrderRow o = store.lock(p.organizationId(), p.facilityId(), id).orElseThrow(LabService::notFound);
        switch (o.status()) {
            case "RECEIVED", "RESULTED", "RELEASED" -> { }
            case "REFUSED" -> throw new ConflictException("ORDER_REFUSED", "The laboratory refused this order.");
            default -> throw new ConflictException("SPECIMEN_NOT_RECEIVED", "Receive the specimen first.");
        }
        List<ResultRow> pending = store.entered(o.id());
        UUID pendingEntry = pending.isEmpty() ? null : pending.get(0).entryId();
        if (!Objects.equals(pendingEntry, r.replacesEntryId())) {
            throw new ConflictException("RESULTS_CHANGED", pendingEntry == null
                    ? "The results you meant to correct have already been verified or replaced. Reload the order."
                    : "Someone else entered results for this order. Reload it and check theirs first.");
        }
        boolean amendment = o.status().equals("RELEASED");
        String reason = amendment ? blankToNull(r.amendmentReason()) : null;
        if (amendment && reason == null) {
            throw invalid("AMENDMENT_REASON_REQUIRED",
                    "These results have been released. Say why they are being changed.");
        }
        TestView test = catalogue.find(p.organizationId(), o.testId()).orElseThrow();
        Map<String, ResultValue> values = new HashMap<>();
        for (ResultValue v : r.results()) {
            if (values.put(v.analyteCode(), v) != null) {
                throw invalid("RESULT_DUPLICATE", v.analyteCode() + " appears twice.");
            }
        }
        for (String code : values.keySet()) {
            if (test.analytes().stream().noneMatch(a -> a.code().equals(code))) {
                throw invalid("ANALYTE_UNKNOWN", test.name() + " does not measure " + code + ".");
            }
        }
        PatientFacts patient = patients.requireVisible(o.patientId());
        Map<String, ReadingView> readings = new HashMap<>();
        if (values.values().stream().anyMatch(v -> v.analyserReadingId() != null)) {
            analysers.forOrder(o.id(), o.patientId(), o.facilityId(), test).readings()
                    .forEach(x -> readings.put(x.analyteCode(), x));
        }
        Instant at = now();
        UUID entry = UUID.randomUUID();
        store.supersede(o.id(), "ENTERED", at);
        int position = 0;
        for (AnalyteView a : test.analytes()) {
            ResultValue v = values.get(a.code());
            if (v == null) {
                throw invalid("RESULT_MISSING", "Enter a result for " + a.name() + ".");
            }
            ReadingView reading = null;
            if (v.analyserReadingId() != null) {
                reading = accepted(a, v, readings.get(a.code()));
                v = new ResultValue(a.code(), reading.numericValue(), reading.textValue(), reading.id());
            }
            BigDecimal number = null;
            String text = null;
            LabRules.Range range = null;
            String flag = null;
            if (a.resultType().equals("NUMERIC")) {
                number = v.numericValue();
                if (number == null || v.textValue() != null) {
                    throw invalid("RESULT_NUMBER_REQUIRED", a.name() + " is a number.");
                }
                int decimals = a.decimals() == null ? 4 : a.decimals();
                if (LabStore.plain(number).scale() > decimals) {
                    throw invalid("RESULT_PRECISION", a.name() + " is reported to " + decimals + " decimal places.");
                }
                if (number.abs().compareTo(LARGEST) > 0) {
                    throw invalid("RESULT_TOO_LARGE", a.name() + " is larger than the laboratory can record.");
                }
                range = LabRules.rangeFor(catalogue.ranges(test.id(), a.code()), patient.sex(), patient.ageYears())
                        .orElse(null);
                flag = LabRules.flag(number, range);
            } else {
                text = blankToNull(v.textValue());
                if (text == null || v.numericValue() != null) {
                    throw invalid("RESULT_TEXT_REQUIRED", a.name() + " is reported in words.");
                }
            }
            store.insertResult(new LabStore.NewResult(UUID.randomUUID(), o.id(), o.organizationId(), entry,
                    position++, a.code(), a.name(), number, text, a.unit(),
                    range == null ? null : range.low(), range == null ? null : range.high(),
                    range == null ? null : range.criticalLow(), range == null ? null : range.criticalHigh(),
                    range == null ? null : range.label(), flag, p.userId(), Workplace.signedInName(), at, reason,
                    reading == null ? null : reading.id(), reading == null ? null : reading.analyserName()));
        }
        if (o.status().equals("RECEIVED")) {
            store.setStatus(o.id(), "RESULTED");
        }
        return reread(p, id);
    }

    /** The reading a technician accepts must still be the newest for that analyte, and usable. */
    private static ReadingView accepted(AnalyteView a, ResultValue v, ReadingView latest) {
        if (v.numericValue() != null || v.textValue() != null) {
            throw invalid("RESULT_TWO_SOURCES", "Either accept the analyser's value for " + a.name() + " or type one.");
        }
        if (latest == null || !latest.id().equals(v.analyserReadingId())) {
            throw new ConflictException("ANALYSER_READING_CHANGED", "The analyser has sent something newer for "
                    + a.name() + ", or this value is not for this specimen. Reload the order and check it.");
        }
        if (latest.problem() != null) {
            throw invalid("ANALYSER_READING_UNUSABLE", a.name() + ": " + latest.problem());
        }
        return latest;
    }

    /** The doctor or ward was told of the critical values, and read them back. */
    @Transactional
    @Audited(action = "LAB_CRITICAL_CALL", resourceType = "lab_order")
    public OrderView recordCriticalCall(UUID id, CriticalCallRequest r) {
        TenantContext.Principal p = Workplace.require();
        OrderRow o = store.lock(p.organizationId(), p.facilityId(), id).orElseThrow(LabService::notFound);
        if (store.recordCriticalCall(o.id(), r.calledTo().strip(), p.userId(), now()) == 0) {
            throw new ConflictException("NO_CRITICAL_VALUES", "No critical value is waiting on this order.");
        }
        return reread(p, id);
    }

    @Transactional
    @Audited(action = "LAB_RESULT_VERIFY", resourceType = "lab_order")
    public OrderView verify(UUID id) {
        TenantContext.Principal p = Workplace.require();
        OrderRow o = store.lock(p.organizationId(), p.facilityId(), id).orElseThrow(LabService::notFound);
        List<ResultRow> pending = store.entered(o.id());
        if (pending.isEmpty()) {
            throw new ConflictException("NOTHING_TO_VERIFY", "No results are waiting for verification on this order.");
        }
        List<ResultRow> critical = pending.stream().filter(x -> LabRules.critical(x.flag())).toList();
        if (critical.stream().anyMatch(x -> x.criticalCalledAt() == null)) {
            throw new ConflictException("CRITICAL_CALL_REQUIRED",
                    "Record who was told of the critical values, and that they read them back, before releasing.");
        }
        if (critical.stream().anyMatch(x -> p.userId().equals(x.enteredBy()))) {
            throw new ConflictException("SECOND_PERSON_REQUIRED",
                    "A critical value is verified by someone other than the person who entered it.");
        }
        boolean amendment = o.status().equals("RELEASED");
        Instant at = now();
        store.supersede(o.id(), "VERIFIED", at);
        store.verifyEntered(o.id(), p.userId(), Workplace.signedInName(), at);
        store.release(o.id(), at);

        Map<String, Object> event = new LinkedHashMap<>();
        event.put("labOrderId", o.id().toString());
        event.put("clinicalOrderId", o.clinicalOrderId() == null ? null : o.clinicalOrderId().toString());
        event.put("encounterId", o.encounterId().toString());
        event.put("patientId", o.patientId().toString());
        event.put("organizationId", o.organizationId().toString());
        event.put("facilityId", o.facilityId().toString());
        event.put("testCode", o.testCode());
        event.put("amended", amendment);
        event.put("hasCritical", !critical.isEmpty());
        event.put("releasedAt", at.toString());
        outbox.record(AGGREGATE, o.id(), "LabResultReleased", 1, event, o.organizationId(), o.facilityId());
        return reread(p, id);
    }

    /** The doctor has seen the released results. An amendment asks for a fresh review. */
    @Transactional
    @Audited(action = "LAB_RESULT_REVIEW", resourceType = "lab_order")
    public OrderView review(UUID id) {
        TenantContext.Principal p = Workplace.require();
        OrderRow o = store.lock(p.organizationId(), p.facilityId(), id).orElseThrow(LabService::notFound);
        patients.requireVisible(o.patientId());
        if (!o.status().equals("RELEASED")) {
            throw new ConflictException("NOT_RELEASED", "These results have not been released yet.");
        }
        if (o.awaitingReview()) {
            store.review(o.id(), p.userId(), Workplace.signedInName(), now());
        }
        return reread(p, id);
    }

    private OrderView reread(TenantContext.Principal p, UUID id) {
        return views(List.of(store.find(p.organizationId(), p.facilityId(), id).orElseThrow())).get(0);
    }

    /** Laboratory staff see results waiting for verification; everyone else sees released results only. */
    private List<OrderView> views(List<OrderRow> rows) {
        boolean labStaff = has("lab.process") || has("lab.verify");
        List<UUID> ids = rows.stream().map(OrderRow::id).toList();
        Map<UUID, List<SampleView>> samples = store.samples(ids);
        Map<UUID, List<ResultView>> results = store.results(ids, true);
        Map<UUID, Collecting> collecting = catalogue.collecting(rows.stream().map(OrderRow::testId)
                .filter(Objects::nonNull).toList());
        return rows.stream().map(o -> {
            Collecting how = o.testId() == null ? Collecting.UNKNOWN
                    : collecting.getOrDefault(o.testId(), Collecting.UNKNOWN);
            List<ResultView> all = results.getOrDefault(o.id(), List.of());
            List<ResultView> pending = all.stream().filter(x -> x.status().equals("ENTERED")).toList();
            List<ResultView> shown = labStaff ? all : all.stream().filter(x -> x.status().equals("VERIFIED")).toList();
            return new OrderView(o.id(), o.clinicalOrderId(), o.encounterId(), o.patientId(), o.testId(),
                    o.testCode(), o.testName(), o.specimenType(), o.priority(), o.status(), o.refusedReason(),
                    o.orderedAt(), o.orderingClinicianName(), o.releasedAt(), store.amended(o.id()),
                    o.awaitingReview(), o.reviewedByName(), o.reviewedAt(), !pending.isEmpty(),
                    pending.stream().anyMatch(x -> LabRules.critical(x.flag()) && x.criticalCalledAt() == null),
                    samples.getOrDefault(o.id(), List.of()), shown, o.clinicalIndication(), o.instructions(),
                    how.container(), how.instructions());
        }).toList();
    }

    static boolean has(String permission) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getAuthorities().stream()
                .anyMatch(a -> a.getAuthority().equals("PERM_" + permission));
    }

    private Instant now() {
        return Instant.now(clock).truncatedTo(ChronoUnit.MICROS);
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }

    private static NotFoundException notFound() {
        return new NotFoundException("LAB_ORDER_NOT_FOUND", "No laboratory order with that identifier here.");
    }

    private static DomainException invalid(String code, String message) {
        return new DomainException(code, message, HttpStatus.BAD_REQUEST);
    }
}
