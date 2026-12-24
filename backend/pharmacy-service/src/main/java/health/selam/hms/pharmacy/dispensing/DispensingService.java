package health.selam.hms.pharmacy.dispensing;

import health.selam.hms.common.audit.Audited;
import health.selam.hms.common.error.ConflictException;
import health.selam.hms.common.error.DomainException;
import health.selam.hms.common.error.NotFoundException;
import health.selam.hms.common.outbox.OutboxRecorder;
import health.selam.hms.common.patient.PatientDirectory;
import health.selam.hms.common.tenant.TenantContext;
import health.selam.hms.common.tenant.Workplace;
import health.selam.hms.pharmacy.PharmacyDay;
import health.selam.hms.pharmacy.PharmacyRules;
import health.selam.hms.pharmacy.PharmacyRules.Allocation;
import health.selam.hms.pharmacy.PharmacyRules.Lot;
import health.selam.hms.pharmacy.PharmacyRules.Plan;
import health.selam.hms.pharmacy.dispensing.DispensingDtos.DispenseLine;
import health.selam.hms.pharmacy.dispensing.DispensingDtos.DispenseRequest;
import health.selam.hms.pharmacy.dispensing.DispensingDtos.IncomingPrescription;
import health.selam.hms.pharmacy.dispensing.DispensingDtos.ItemView;
import health.selam.hms.pharmacy.dispensing.DispensingDtos.PrescriptionView;
import health.selam.hms.pharmacy.dispensing.DispensingDtos.QueueEntry;
import health.selam.hms.pharmacy.dispensing.PrescriptionStore.Filing;
import health.selam.hms.pharmacy.dispensing.PrescriptionStore.Item;
import health.selam.hms.pharmacy.dispensing.PrescriptionStore.Prescription;
import health.selam.hms.pharmacy.formulary.FormularyDtos.MedicineView;
import health.selam.hms.pharmacy.formulary.FormularyStore;
import health.selam.hms.pharmacy.stock.Ledger;
import health.selam.hms.pharmacy.stock.StockStore;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Prescriptions from consultations, verified by a pharmacist, then dispensed
 * from the batch that expires first. A controlled medicine is dispensed by a
 * second pharmacist, who is not the one who verified it, and both are named in
 * the controlled register.
 */
@Service
public class DispensingService {

    public static final String AGGREGATE = "pharmacy";
    private static final Logger log = LoggerFactory.getLogger(DispensingService.class);
    private static final String CLOSED = "This facility is closed, so its pharmacy cannot dispense.";

    private final PrescriptionStore store;
    private final FormularyStore formulary;
    private final StockStore stock;
    private final Ledger ledger;
    private final PatientDirectory patients;
    private final OutboxRecorder outbox;
    private final PharmacyDay day;

    public DispensingService(PrescriptionStore store, FormularyStore formulary, StockStore stock, Ledger ledger,
                             PatientDirectory patients, OutboxRecorder outbox, PharmacyDay day) {
        this.store = store;
        this.formulary = formulary;
        this.stock = stock;
        this.ledger = ledger;
        this.patients = patients;
        this.outbox = outbox;
        this.day = day;
    }

    /** Files a medication order. An order for a medicine the formulary does not list is filed as rejected. */
    @Transactional
    public void receive(IncomingPrescription in) {
        Optional<MedicineView> listed = formulary.byCode(in.organizationId(), in.medicineCode());
        String fallbackName = in.itemName() == null ? in.medicineCode() : in.itemName();
        Filing filing;
        if (listed.isEmpty()) {
            filing = new Filing(null, fallbackName, null, false, "REJECTED",
                    "The formulary has no medicine with the code " + in.medicineCode() + ".");
        } else if (!listed.get().active()) {
            MedicineView m = listed.get();
            filing = new Filing(m.id(), m.displayName(), m.unitOfIssue(), m.controlled(), "REJECTED",
                    m.displayName() + " is no longer in the formulary.");
        } else {
            MedicineView m = listed.get();
            filing = new Filing(m.id(), m.displayName(), m.unitOfIssue(), m.controlled(), "PENDING", null);
        }
        UUID prescriptionId = store.ensurePrescription(in);
        store.lockById(prescriptionId);
        if (!store.insertItem(prescriptionId, in, filing)) {
            return;
        }
        if (filing.rejectedReason() != null) {
            log.warn("Medication order {} filed as rejected: {}", in.clinicalOrderId(), filing.rejectedReason());
        }
        restate(prescriptionId);
    }

    @Transactional(readOnly = true)
    public List<QueueEntry> queue(boolean open) {
        TenantContext.Principal p = Workplace.require();
        return store.queue(p.organizationId(), p.facilityId(), open);
    }

    @Transactional(readOnly = true)
    @Audited(action = "PRESCRIPTION_READ", resourceType = "prescription")
    public PrescriptionView get(UUID id) {
        TenantContext.Principal p = Workplace.require();
        Prescription rx = store.find(p.organizationId(), p.facilityId(), id).orElseThrow(DispensingService::notFound);
        patients.requireVisible(rx.patientId());
        return view(p, rx, true);
    }

    /** The consultation's prescription as its clinicians see it, without the stock detail. */
    @Transactional(readOnly = true)
    @Audited(action = "PRESCRIPTION_READ", resourceType = "prescription")
    public Optional<PrescriptionView> ofEncounter(UUID encounterId) {
        TenantContext.Principal p = Workplace.require();
        Optional<Prescription> rx = store.byEncounter(p.organizationId(), encounterId)
                .filter(r -> TenantContext.canAccessFacility(r.facilityId()));
        rx.ifPresent(r -> patients.requireVisible(r.patientId()));
        boolean pharmacist = hasPermission("pharmacy.dispense") && rx.map(r -> r.facilityId().equals(p.facilityId()))
                .orElse(false);
        return rx.map(r -> view(p, r, pharmacist));
    }

    @Transactional
    @Audited(action = "PRESCRIPTION_VERIFY", resourceType = "prescription")
    public PrescriptionView verify(UUID id, UUID itemId) {
        TenantContext.Principal p = Workplace.require();
        PharmacyDay.Today today = day.at(p.organizationId(), p.facilityId(), CLOSED);
        Prescription rx = store.lock(p.organizationId(), p.facilityId(), id).orElseThrow(DispensingService::notFound);
        patients.requireActive(rx.patientId());
        Item item = item(rx, itemId);
        if (!"PENDING".equals(item.status())) {
            throw new ConflictException("ITEM_NOT_PENDING", item.medicineName() + " is " + label(item.status())
                    + ", not waiting for verification.");
        }
        MedicineView m = formulary.find(p.organizationId(), item.medicineId()).orElseThrow();
        if (!m.active()) {
            throw new ConflictException("MEDICINE_INACTIVE", m.displayName() + " is no longer in the formulary. "
                    + "Reject the item and ask the prescriber for an alternative.");
        }
        store.verify(item.id(), p.userId(), Workplace.signedInName(), today.now());
        restate(rx.id());

        // Billing charges it now, so the patient pays before it is given out.
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("prescriptionId", rx.id().toString());
        event.put("prescriptionItemId", item.id().toString());
        event.put("encounterId", rx.encounterId().toString());
        event.put("patientId", rx.patientId().toString());
        event.put("organizationId", p.organizationId().toString());
        event.put("facilityId", p.facilityId().toString());
        event.put("medicineCode", item.medicineCode());
        event.put("medicineName", item.medicineName());
        event.put("quantity", plain(item.remaining()));
        event.put("verifiedBy", p.userId().toString());
        event.put("verifiedByName", Workplace.signedInName());
        event.put("verifiedAt", today.now().toString());
        outbox.record(AGGREGATE, rx.id(), "MedicationVerified", 1, event, p.organizationId(), p.facilityId());
        return view(p, store.find(p.organizationId(), p.facilityId(), id).orElseThrow(), true);
    }

    @Transactional
    @Audited(action = "PRESCRIPTION_REJECT", resourceType = "prescription")
    public PrescriptionView reject(UUID id, UUID itemId, String reason) {
        TenantContext.Principal p = Workplace.require();
        day.at(p.organizationId(), p.facilityId(), CLOSED);
        Prescription rx = store.lock(p.organizationId(), p.facilityId(), id).orElseThrow(DispensingService::notFound);
        patients.requireVisible(rx.patientId());
        Item item = item(rx, itemId);
        boolean open = "PENDING".equals(item.status()) || "VERIFIED".equals(item.status());
        if (!open || item.dispensedQuantity().signum() > 0) {
            throw new ConflictException("ITEM_NOT_REJECTABLE", item.medicineName() + " is " + label(item.status())
                    + ". Only an item nothing has been given from can be rejected.");
        }
        if (item.payment() != null && "PAID".equals(item.payment().basis())) {
            throw new ConflictException("ITEM_PAID", item.medicineName() + " is paid for on invoice "
                    + item.payment().invoiceNumber() + ". Refunds are not built yet, so it cannot be rejected here.");
        }
        store.reject(item.id(), reason.trim());
        restate(rx.id());
        if ("VERIFIED".equals(item.status())) {
            // It was charged when verified: billing takes the charge back off the invoice if it is still open.
            Map<String, Object> event = new LinkedHashMap<>();
            event.put("prescriptionId", rx.id().toString());
            event.put("prescriptionItemId", item.id().toString());
            event.put("organizationId", p.organizationId().toString());
            event.put("facilityId", p.facilityId().toString());
            outbox.record(AGGREGATE, rx.id(), "PrescriptionItemRejected", 1, event, p.organizationId(),
                    p.facilityId());
        }
        return view(p, store.find(p.organizationId(), p.facilityId(), id).orElseThrow(), true);
    }

    @Transactional
    @Audited(action = "MEDICATION_DISPENSE", resourceType = "prescription")
    public PrescriptionView dispense(UUID id, DispenseRequest request) {
        TenantContext.Principal p = Workplace.require();
        PharmacyDay.Today today = day.at(p.organizationId(), p.facilityId(), CLOSED);
        Prescription rx = store.lock(p.organizationId(), p.facilityId(), id).orElseThrow(DispensingService::notFound);
        patients.requireActive(rx.patientId());

        Map<UUID, Item> items = new HashMap<>();
        store.items(rx.id()).forEach(i -> items.put(i.id(), i));
        Set<UUID> seen = new HashSet<>();
        UUID checker = null;
        String checkerName = null;
        // Lines grouped by medicine, in a fixed order, so two counters never lock stock in opposite orders.
        Map<UUID, List<DispenseLine>> byMedicine = new TreeMap<>();
        for (DispenseLine line : request.lines()) {
            if (!seen.add(line.itemId())) {
                throw new DomainException("DUPLICATE_LINE", "Each item is listed once.", HttpStatus.BAD_REQUEST);
            }
            Item item = items.get(line.itemId());
            if (item == null) {
                throw new NotFoundException("ITEM_NOT_FOUND", "That item is not on this prescription.");
            }
            if (!"VERIFIED".equals(item.status()) && !"PARTIALLY_DISPENSED".equals(item.status())) {
                throw new ConflictException("ITEM_NOT_VERIFIED", item.medicineName() + " is " + label(item.status())
                        + ". A pharmacist verifies an item before it is dispensed.");
            }
            if (!item.cleared()) {
                throw new ConflictException("PAYMENT_REQUIRED", item.medicineName() + " is not paid for yet. Send "
                        + "the patient to the cashier; it can be given once the invoice is paid, or once a billing "
                        + "supervisor defers payment.");
            }
            if (line.quantity().compareTo(item.remaining()) > 0) {
                throw new ConflictException("QUANTITY_EXCEEDS_PRESCRIBED", "Only " + plain(item.remaining()) + " "
                        + unit(item) + " of " + item.medicineName() + " remain to be given.");
            }
            if (item.controlled()) {
                if (item.verifiedBy().equals(p.userId())) {
                    throw new ConflictException("SECOND_PHARMACIST_REQUIRED", item.medicineName() + " is a controlled "
                            + "medicine. You verified it, so another pharmacist dispenses it.");
                }
                if (checker != null && !checker.equals(item.verifiedBy())) {
                    throw new ConflictException("MIXED_CHECKERS", "These controlled medicines were verified by "
                            + "different pharmacists. Dispense them separately, so each entry names its checker.");
                }
                checker = item.verifiedBy();
                checkerName = item.verifiedByName();
            }
            byMedicine.computeIfAbsent(item.medicineId(), k -> new ArrayList<>()).add(line);
        }

        UUID recordId = UUID.randomUUID();
        store.insertDispensing(recordId, rx.id(), p.organizationId(), p.facilityId(), p.userId(),
                Workplace.signedInName(), checker, checkerName, request.counselled(), today.now());
        List<Map<String, Object>> eventLines = new ArrayList<>();
        for (Map.Entry<UUID, List<DispenseLine>> group : byMedicine.entrySet()) {
            List<Lot> lots = new ArrayList<>(stock.lockLots(p.facilityId(), group.getKey()));
            for (DispenseLine line : group.getValue()) {
                Item item = items.get(line.itemId());
                Plan plan = PharmacyRules.plan(lots, line.quantity(), today.date());
                if (!plan.complete()) {
                    throw new ConflictException("INSUFFICIENT_STOCK", "Only " + plain(plan.planned()) + " "
                            + unit(item) + " of " + item.medicineName() + " are in usable stock here. Dispense what "
                            + "there is, and the rest later.");
                }
                for (Allocation a : plan.allocations()) {
                    BigDecimal before = item.controlled() ? ledger.balance(p.facilityId(), item.medicineId())
                            : BigDecimal.ZERO;
                    stock.change(a.stockId(), a.quantity().negate(), today.now());
                    ledger.record(new Ledger.Entry(p.organizationId(), p.facilityId(), item.medicineId(),
                            item.controlled(), a.batchId(), "DISPENSE", a.quantity().negate(), null, "DISPENSING",
                            recordId, p.userId(), Workplace.signedInName(), item.controlled() ? checker : null,
                            today.now()), before);
                    store.insertDispensedLine(recordId, item.id(), a.batchId(), a.quantity());
                    lots = taken(lots, a);
                }
                store.addDispensed(item.id(), line.quantity());
                Map<String, Object> l = new LinkedHashMap<>();
                l.put("prescriptionItemId", item.id().toString());
                l.put("clinicalOrderId", item.clinicalOrderId() == null ? null : item.clinicalOrderId().toString());
                l.put("medicineCode", item.medicineCode());
                l.put("medicineName", item.medicineName());
                l.put("quantity", line.quantity().stripTrailingZeros().toPlainString());
                eventLines.add(l);
            }
        }
        restate(rx.id());

        Map<String, Object> event = new LinkedHashMap<>();
        event.put("dispensingId", recordId.toString());
        event.put("prescriptionId", rx.id().toString());
        event.put("encounterId", rx.encounterId().toString());
        event.put("patientId", rx.patientId().toString());
        event.put("organizationId", p.organizationId().toString());
        event.put("facilityId", p.facilityId().toString());
        event.put("lines", eventLines);
        event.put("dispensedAt", today.now().toString());
        outbox.record(AGGREGATE, rx.id(), "MedicationDispensed", 1, event, p.organizationId(), p.facilityId());
        return view(p, store.find(p.organizationId(), p.facilityId(), id).orElseThrow(), true);
    }

    /**
     * Billing's {@code ChargesCleared}: the medicines on a paid or deferred invoice may be given out. Items of
     * another organisation, or already cleared, are left as they are.
     */
    @Transactional
    public void paymentCleared(UUID organizationId, List<UUID> itemIds, String basis, String invoiceNumber,
                               String clearedByName, java.time.Instant at, String reason) {
        for (UUID item : itemIds) {
            if (!store.clearPayment(item, organizationId, basis, invoiceNumber, clearedByName, at, reason)) {
                log.info("Item {} was not cleared by {} on {}: unknown here, or cleared already", item, basis,
                        invoiceNumber);
            }
        }
    }

    /** The lots after an allocation was drawn from one, for the next line of the same medicine. */
    private static List<Lot> taken(List<Lot> lots, Allocation a) {
        return lots.stream().map(l -> l.stockId().equals(a.stockId())
                ? new Lot(l.stockId(), l.batchId(), l.batchNumber(), l.expiry(), l.batchStatus(),
                        l.available().subtract(a.quantity()), l.reserved())
                : l).toList();
    }

    private void restate(UUID prescriptionId) {
        List<PharmacyRules.ItemState> states = store.items(prescriptionId).stream()
                .map(i -> new PharmacyRules.ItemState(i.status(), i.dispensedQuantity())).toList();
        store.setStatus(prescriptionId, PharmacyRules.prescriptionStatus(states));
    }

    private PrescriptionView view(TenantContext.Principal p, Prescription rx, boolean withStock) {
        PharmacyDay.Today today = withStock ? day.at(p.organizationId(), p.facilityId(), CLOSED) : null;
        List<ItemView> items = store.items(rx.id()).stream().map(i -> {
            BigDecimal onHand = null;
            List<Allocation> plan = null;
            if (withStock && i.medicineId() != null) {
                List<Lot> lots = stock.lots(p.facilityId(), i.medicineId());
                onHand = lots.stream().filter(l -> l.dispensable(today.date())).map(Lot::free)
                        .reduce(BigDecimal.ZERO, BigDecimal::add);
                plan = i.remaining().signum() > 0 && !"REJECTED".equals(i.status())
                        ? PharmacyRules.plan(lots, i.remaining(), today.date()).allocations() : List.of();
            }
            return new ItemView(i.id(), i.clinicalOrderId(), i.medicineId(), i.medicineCode(), i.medicineName(),
                    i.dose(), i.route(), i.frequency(), i.durationDays(), i.quantity(), i.dispensedQuantity(),
                    i.unitOfIssue(), i.controlled(), i.priority(), i.instructions(), i.safetyOverrideReason(),
                    i.status(), i.verifiedBy(), i.verifiedByName(), i.verifiedAt(), i.rejectedReason(), onHand, plan,
                    i.payment());
        }).toList();
        return new PrescriptionView(rx.id(), rx.encounterId(), rx.patientId(), rx.prescriberId(), rx.prescriberName(),
                rx.status(), rx.prescribedAt(), items, store.dispensings(rx.id()));
    }

    private Item item(Prescription rx, UUID itemId) {
        return store.items(rx.id()).stream().filter(i -> i.id().equals(itemId)).findFirst().orElseThrow(() ->
                new NotFoundException("ITEM_NOT_FOUND", "That item is not on this prescription."));
    }

    private static boolean hasPermission(String permission) {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getAuthorities().stream().map(GrantedAuthority::getAuthority)
                .anyMatch(("PERM_" + permission)::equals);
    }

    private static String label(String status) {
        return status.toLowerCase().replace('_', ' ');
    }

    private static String unit(Item item) {
        return item.unitOfIssue() == null ? "units" : item.unitOfIssue().toLowerCase().replace('_', ' ');
    }

    private static String plain(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString();
    }

    private static NotFoundException notFound() {
        return new NotFoundException("PRESCRIPTION_NOT_FOUND", "No prescription with that identifier here.");
    }
}
