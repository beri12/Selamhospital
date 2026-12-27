package health.selam.hms.laboratory.collection;

import health.selam.hms.common.audit.Audited;
import health.selam.hms.common.error.ConflictException;
import health.selam.hms.common.error.DomainException;
import health.selam.hms.common.error.NotFoundException;
import health.selam.hms.common.facility.FacilityReference;
import health.selam.hms.common.facility.FacilityReferences;
import health.selam.hms.common.patient.PatientDirectory;
import health.selam.hms.common.patient.PatientDirectory.PatientDemographics;
import health.selam.hms.common.tenant.TenantContext;
import health.selam.hms.common.tenant.Workplace;
import health.selam.hms.laboratory.LabRules;
import health.selam.hms.laboratory.catalogue.CatalogueStore;
import health.selam.hms.laboratory.catalogue.CatalogueStore.Collecting;
import health.selam.hms.laboratory.collection.CollectionDtos.CollectRequest;
import health.selam.hms.laboratory.collection.CollectionDtos.CollectedRow;
import health.selam.hms.laboratory.collection.CollectionDtos.CollectionView;
import health.selam.hms.laboratory.collection.CollectionDtos.ConfirmedBy;
import health.selam.hms.laboratory.collection.CollectionDtos.Identity;
import health.selam.hms.laboratory.collection.CollectionDtos.LabelRequest;
import health.selam.hms.laboratory.collection.CollectionDtos.LabelView;
import health.selam.hms.laboratory.collection.CollectionDtos.ProblemReason;
import health.selam.hms.laboratory.collection.CollectionDtos.ProblemRequest;
import health.selam.hms.laboratory.collection.CollectionDtos.ProblemView;
import health.selam.hms.laboratory.collection.CollectionDtos.WaitingRow;
import health.selam.hms.laboratory.collection.CollectionStore.Labelled;
import health.selam.hms.laboratory.orders.LabDtos.SampleView;
import health.selam.hms.laboratory.orders.LabStore;
import health.selam.hms.laboratory.orders.LabStore.OrderRow;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Taking specimens: what is waiting and how to take it, the check of who the
 * patient is, the barcodes and their labels, and why a specimen could not be
 * taken. The service compares the card and date of birth with the record
 * itself, so the record of the check does not rest on the screen.
 */
@Service
public class CollectionService {

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyMMdd");
    private static final int LIST_LIMIT = 200;

    private final CollectionStore store;
    private final LabStore orders;
    private final CatalogueStore catalogue;
    private final PatientDirectory patients;
    private final FacilityReferences facilities;
    private final Clock clock;

    public CollectionService(CollectionStore store, LabStore orders, CatalogueStore catalogue,
                             PatientDirectory patients, FacilityReferences facilities, Clock clock) {
        this.store = store;
        this.orders = orders;
        this.catalogue = catalogue;
        this.patients = patients;
        this.facilities = facilities;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    @Audited(action = "LAB_COLLECTION_READ", resourceType = "lab_order")
    public CollectionView list() {
        TenantContext.Principal p = Workplace.require();
        List<OrderRow> rows = orders.worklist(p.organizationId(), p.facilityId(), "collect", null, LIST_LIMIT);
        List<UUID> ids = rows.stream().map(OrderRow::id).toList();
        Map<UUID, List<SampleView>> samples = orders.samples(ids);
        Map<UUID, List<ProblemView>> problems = store.problems(ids);
        Map<UUID, Collecting> collecting = catalogue.collecting(rows.stream().map(OrderRow::testId)
                .filter(Objects::nonNull).distinct().toList());
        List<WaitingRow> waiting = rows.stream().map(o -> {
            Collecting how = o.testId() == null ? Collecting.UNKNOWN
                    : collecting.getOrDefault(o.testId(), Collecting.UNKNOWN);
            // Waiting again after a specimen means the last one was rejected.
            SampleView rejected = last(samples.get(o.id()));
            ProblemView problem = last(problems.get(o.id()));
            return new WaitingRow(o.id(), o.patientId(), o.testName(), o.specimenType(), how.container(),
                    how.instructions(), o.priority(), o.orderedAt(), o.orderingClinicianName(),
                    o.clinicalIndication(), o.instructions(), rejected == null ? null : rejected.rejectionReason(),
                    rejected == null ? null : rejected.rejectedAt(), problem);
        }).toList();
        return new CollectionView(waiting, store.collected(p.organizationId(), p.facilityId(), LIST_LIMIT));
    }

    /** Records specimens taken from one patient in one visit: all of them, or none. */
    @Transactional
    @Audited(action = "LAB_SPECIMEN_COLLECT", resourceType = "patient")
    public List<CollectedRow> collect(UUID patientId, CollectRequest r) {
        TenantContext.Principal p = Workplace.require();
        // Before any row is locked: the patient service is asked over the network.
        String checks = identify(p, patientId, r.identity());
        FacilityReference f = facilities.requireOpen(p.organizationId(), p.facilityId(),
                "Specimens cannot be collected there.");
        ZoneId zone = f.timeZone() == null ? ZoneOffset.UTC : ZoneId.of(f.timeZone());
        Instant at = now();
        LocalDate day = at.atZone(zone).toLocalDate();
        for (OrderRow o : lockWaiting(p, r.orderIds())) {
            if (!o.patientId().equals(patientId)) {
                throw new ConflictException("ANOTHER_PATIENTS_ORDER",
                        o.testName() + " was ordered for another patient. Open the list again.");
            }
            String barcode = LabRules.barcode(f.code(), DAY.format(day),
                    orders.nextBarcodeSequence(f.facilityId(), day));
            orders.insertSample(UUID.randomUUID(), o, barcode, p.userId(), Workplace.signedInName(), at,
                    r.identity().confirmedBy().name(), blankToNull(r.identity().confirmedByName()), checks);
            orders.setStatus(o.id(), "COLLECTED");
        }
        return store.collectedFor(p.organizationId(), p.facilityId(), r.orderIds());
    }

    /** Which identifiers matched the record. Refuses unless the name and at least one more are confirmed. */
    private String identify(TenantContext.Principal p, UUID patientId, Identity i) {
        PatientDemographics who = patients.requireActiveDemographics(patientId, p.facilityId());
        if (!i.nameConfirmed()) {
            throw invalid("IDENTITY_NAME_REQUIRED",
                    "Ask for the patient's full name, and compare it with the record, before taking a specimen.");
        }
        if (i.confirmedBy() != ConfirmedBy.PATIENT && blankToNull(i.confirmedByName()) == null) {
            throw invalid("IDENTITY_WITNESS_REQUIRED", "Write who confirmed the patient's name.");
        }
        String card = blankToNull(i.cardNumber());
        if (card == null && i.dateOfBirth() == null) {
            throw invalid("IDENTITY_SECOND_CHECK_REQUIRED",
                    "A name alone is not enough. Scan the patient's card, or enter the date of birth they give.");
        }
        if (card != null && !patients.lookup(card).equals(patientId)) {
            throw new ConflictException("IDENTITY_MISMATCH",
                    "That card belongs to another patient. Do not take the specimen until you know who this is.");
        }
        if (i.dateOfBirth() != null && !i.dateOfBirth().equals(who.dateOfBirth())) {
            throw new ConflictException("IDENTITY_MISMATCH", who.dateOfBirth() == null
                    ? "This record has no date of birth to compare. Use the patient's card."
                    : "That date of birth is not the one on the record. "
                      + "Do not take the specimen until you know who this is. The patient's card can settle it.");
        }
        return Stream.of(card == null ? null : "CARD", i.dateOfBirth() == null ? null : "DATE_OF_BIRTH")
                .filter(Objects::nonNull).collect(Collectors.joining(","));
    }

    /** The specimen could not be taken. The orders keep waiting, and the doctor sees why. */
    @Transactional
    @Audited(action = "LAB_COLLECTION_PROBLEM", resourceType = "lab_order")
    public void problem(ProblemRequest r) {
        TenantContext.Principal p = Workplace.require();
        String note = blankToNull(r.note());
        if (r.reason() == ProblemReason.OTHER && note == null) {
            throw invalid("PROBLEM_NOTE_REQUIRED", "Write what happened.");
        }
        List<OrderRow> rows = lockWaiting(p, r.orderIds());
        rows.stream().map(OrderRow::patientId).distinct().forEach(patients::requireVisible);
        Instant at = now();
        for (OrderRow o : rows) {
            store.insertProblem(p.organizationId(), p.facilityId(), o.id(), r.reason().name(), note, p.userId(),
                    Workplace.signedInName(), at);
        }
    }

    /** What to print on the tubes. Each printing is kept, and a second label for a tube needs a reason. */
    @Transactional
    @Audited(action = "LAB_LABEL_PRINT", resourceType = "lab_sample")
    public List<LabelView> labels(LabelRequest r) {
        TenantContext.Principal p = Workplace.require();
        List<UUID> ids = r.sampleIds().stream().distinct().toList();
        List<Labelled> samples = store.lockForLabels(p.organizationId(), p.facilityId(), ids);
        if (samples.size() != ids.size()) {
            throw new NotFoundException("SPECIMEN_NOT_FOUND", "No specimen with that identifier was collected here.");
        }
        String reason = blankToNull(r.reason());
        Map<UUID, PatientDemographics> people = new HashMap<>();
        Instant at = now();
        List<LabelView> out = new ArrayList<>();
        for (Labelled s : samples) {
            if (s.status().equals("REJECTED")) {
                throw new ConflictException("SPECIMEN_REJECTED",
                        "Specimen " + s.barcode() + " was rejected. Collect it again for a new label.");
            }
            int number = store.labelsPrinted(s.id()) + 1;
            if (number > 1 && reason == null) {
                throw new ConflictException("REPRINT_REASON_REQUIRED", "The label for " + s.barcode()
                        + " has been printed before. Say why another is needed.");
            }
            PatientDemographics who = people.computeIfAbsent(s.patientId(),
                    id -> patients.requireVisibleDemographics(id, p.facilityId()));
            store.insertPrint(p.organizationId(), s.id(), number, number == 1 ? null : reason, p.userId(),
                    Workplace.signedInName(), at);
            String name = Stream.of(who.firstName(), who.middleName(), who.lastName())
                    .filter(n -> n != null && !n.isBlank()).collect(Collectors.joining(" "));
            out.add(new LabelView(s.id(), s.barcode(), name, who.dateOfBirth(), who.sex(), who.mrn(), s.testName(),
                    s.specimenType(), s.priority(), s.collectedAt(), number));
        }
        return out;
    }

    /** Locked in one order whatever the request's, so two collectors cannot wait on each other. */
    private List<OrderRow> lockWaiting(TenantContext.Principal p, List<UUID> orderIds) {
        List<OrderRow> rows = new ArrayList<>();
        for (UUID id : orderIds.stream().distinct().sorted().toList()) {
            OrderRow o = orders.lock(p.organizationId(), p.facilityId(), id)
                    .orElseThrow(() -> new NotFoundException("LAB_ORDER_NOT_FOUND",
                            "No laboratory order with that identifier here."));
            if (!o.status().equals("AWAITING_COLLECTION")) {
                throw new ConflictException("NOT_AWAITING_COLLECTION", o.status().equals("REFUSED")
                        ? "The laboratory cannot do this order: " + o.refusedReason()
                        : "A specimen has already been collected for " + o.testName() + ".");
            }
            rows.add(o);
        }
        return rows;
    }

    private static <T> T last(List<T> list) {
        return list == null || list.isEmpty() ? null : list.get(list.size() - 1);
    }

    private Instant now() {
        return Instant.now(clock).truncatedTo(ChronoUnit.MICROS);
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }

    private static DomainException invalid(String code, String message) {
        return new DomainException(code, message, HttpStatus.BAD_REQUEST);
    }
}
