package health.selam.hms.clinical.orders;

import health.selam.hms.common.tenant.Workplace;
import health.selam.hms.clinical.consultation.ConsultationService;
import health.selam.hms.clinical.consultation.EncounterStore;
import health.selam.hms.clinical.consultation.EncounterStore.EncounterRow;
import health.selam.hms.clinical.domain.ClinicalOrder;
import health.selam.hms.clinical.domain.OrderType;
import health.selam.hms.clinical.repository.ClinicalOrderRepository;
import health.selam.hms.clinical.access.CareAccess;
import health.selam.hms.common.audit.Audited;
import health.selam.hms.common.error.ConflictException;
import health.selam.hms.common.error.NotFoundException;
import health.selam.hms.common.outbox.OutboxRecorder;
import health.selam.hms.common.patient.PatientDirectory;
import health.selam.hms.common.tenant.TenantContext;
import health.selam.hms.clinical.imaging.ImagingProcedureReferences;
import health.selam.hms.clinical.imaging.ImagingProcedureReferences.ImagingProcedure;
import health.selam.hms.clinical.labtests.LabTestReferences;
import health.selam.hms.clinical.labtests.LabTestReferences.LabTest;
import health.selam.hms.clinical.medicines.MedicineReferences;
import health.selam.hms.clinical.medicines.MedicineReferences.Medicine;
import health.selam.hms.common.error.AccessDeniedDomainException;
import health.selam.hms.common.error.DomainException;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Orders placed from a consultation. A medication order names a medicine in
 * the pharmacy's formulary, from the copy kept here, with its dose, frequency
 * and quantity, and is placed only by someone who may prescribe. It passes the
 * allergy check first, by the formulary's drug class; a blocked one goes ahead
 * only with a written reason, stored on the order. A laboratory order names a
 * test the laboratory offers. The laboratory and the pharmacy act on orders
 * from the OrderPlaced event.
 */
@Service
public class OrderService {

    private static final Logger log = LoggerFactory.getLogger(OrderService.class);

    private final EncounterStore encounters;
    private final ClinicalOrderRepository orders;
    private final PrescribingSafetyService safety;
    private final PatientDirectory patients;
    private final OutboxRecorder outbox;
    private final LabTestReferences labTests;
    private final ImagingProcedureReferences imaging;
    private final MedicineReferences medicines;
    private final CareAccess care;
    private final Clock clock;

    public OrderService(EncounterStore encounters, ClinicalOrderRepository orders, PrescribingSafetyService safety,
                        PatientDirectory patients, OutboxRecorder outbox, LabTestReferences labTests,
                        MedicineReferences medicines, Clock clock, CareAccess care,
                        ImagingProcedureReferences imaging) {
        this.imaging = imaging;
        this.care = care;
        this.medicines = medicines;
        this.encounters = encounters;
        this.orders = orders;
        this.safety = safety;
        this.patients = patients;
        this.outbox = outbox;
        this.labTests = labTests;
        this.clock = clock;
    }

    @Transactional
    @Audited(action = "ORDER_PLACE", resourceType = "encounter")
    public OrderDtos.OrderResponse place(UUID encounterId, OrderDtos.PlaceOrderRequest request) {
        return placeIn(openEncounter(encounterId), request, null);
    }

    /** One order for each test, with the same priority, indication and note. If one cannot be placed, none is. */
    @Transactional
    @Audited(action = "ORDER_PLACE", resourceType = "encounter")
    public List<OrderDtos.OrderResponse> placeLaboratory(UUID encounterId, OrderDtos.LabOrdersRequest request) {
        if (new HashSet<>(request.testCodes()).size() != request.testCodes().size()) {
            throw new DomainException("TEST_REPEATED", "The same test is in the request twice.", HttpStatus.BAD_REQUEST);
        }
        EncounterRow encounter = openEncounter(encounterId);
        return request.testCodes().stream().map(code -> placeIn(encounter,
                new OrderDtos.PlaceOrderRequest(OrderType.LABORATORY, code, code, blankToNull(request.instructions()),
                        request.priority(), null), blankToNull(request.clinicalIndication()))).toList();
    }

    private EncounterRow openEncounter(UUID encounterId) {
        TenantContext.Principal p = Workplace.require();
        EncounterRow encounter = encounters.lock(p.organizationId(), p.facilityId(), encounterId)
                .orElseThrow(OrderService::notFound);
        patients.requireActive(encounter.patientId());
        if (!encounter.open()) {
            throw new ConflictException("ENCOUNTER_CLOSED", "Orders are placed from an open consultation only.");
        }
        return encounter;
    }

    private OrderDtos.OrderResponse placeIn(EncounterRow encounter, OrderDtos.PlaceOrderRequest request,
                                            String indication) {
        TenantContext.Principal p = Workplace.require();
        UUID encounterId = encounter.id();

        String itemName = request.itemName().strip();
        if (request.orderType() == OrderType.LABORATORY) {
            LabTest test = labTests.byCode(p.organizationId(), request.itemCode()).orElseThrow(() ->
                    new ConflictException("LAB_TEST_UNKNOWN", "The laboratory does not offer a test with the code "
                            + request.itemCode() + ". Choose one from the laboratory's list."));
            if (!test.active()) {
                throw new ConflictException("LAB_TEST_INACTIVE", test.name() + " is not offered at present.");
            }
            itemName = test.name();
        }
        if (request.orderType() == OrderType.IMAGING) {
            ImagingProcedure exam = imaging.byCode(p.organizationId(), request.itemCode()).orElseThrow(() ->
                    new ConflictException("IMAGING_PROCEDURE_UNKNOWN", "Radiology does not offer an examination "
                            + "with the code " + request.itemCode() + ". Choose one from radiology's list."));
            if (!exam.active()) {
                throw new ConflictException("IMAGING_PROCEDURE_INACTIVE", exam.name() + " is not offered at present.");
            }
            itemName = exam.name();
        }

        Medicine medicine = null;
        if (request.orderType() == OrderType.MEDICATION) {
            if (!hasPermission("prescription.write")) {
                throw new AccessDeniedDomainException("Only a prescriber may order a medicine.");
            }
            medicine = medicines.byCode(p.organizationId(), request.itemCode()).orElseThrow(() ->
                    new ConflictException("MEDICINE_UNKNOWN", "The formulary has no medicine with the code "
                            + request.itemCode() + ". Choose one from the formulary."));
            if (!medicine.active()) {
                throw new ConflictException("MEDICINE_INACTIVE", medicine.name() + " is no longer in the formulary.");
            }
            if (isBlank(request.dose()) || isBlank(request.frequency()) || request.quantity() == null) {
                throw new DomainException("MEDICATION_DETAILS_REQUIRED", "A prescription gives the dose, how often, "
                        + "and the quantity to supply.", HttpStatus.BAD_REQUEST);
            }
            itemName = medicine.name();
        }

        String warning = null;
        if (request.orderType() == OrderType.MEDICATION) {
            PrescribingSafetyService.SafetyVerdict verdict =
                    safety.check(encounter.patientId(), p.organizationId(), itemName, medicine.drugClass());
            if (verdict.blocked() && isBlank(request.safetyOverrideReason())) {
                throw new ConflictException("PRESCRIBING_BLOCKED", verdict.message()
                        + " Choose an alternative, or override with a written reason.");
            }
            warning = verdict.message();
        }

        ClinicalOrder order = ClinicalOrder.place(UUID.randomUUID(), encounterId, encounter.patientId(),
                p.organizationId(), encounter.facilityId(), request.orderType(), request.itemCode(),
                itemName, request.instructions(), request.priority(), p.userId(), Workplace.signedInName(),
                Instant.now(clock).truncatedTo(ChronoUnit.MICROS));
        if (medicine != null) {
            order.prescribe(request.dose().strip(), blankToNull(request.route()), request.frequency().strip(),
                    request.durationDays(), request.quantity(), medicine.unitOfIssue());
        }
        if (!isBlank(request.safetyOverrideReason())) {
            order.recordSafetyOverride(request.safetyOverrideReason());
            log.warn("Safety override on order {} by {}", order.getId(), p.userId());
        }
        order.indicatedBy(indication);
        orders.save(order);

        Map<String, Object> event = new LinkedHashMap<>();
        event.put("orderId", order.getId().toString());
        event.put("encounterId", encounterId.toString());
        event.put("organizationId", p.organizationId().toString());
        event.put("facilityId", encounter.facilityId().toString());
        event.put("patientId", encounter.patientId().toString());
        event.put("orderType", order.getOrderType().name());
        event.put("itemCode", order.getItemCode());
        event.put("itemName", order.getItemName());
        if (medicine != null) {
            // Numbers travel as text, so a quantity of 0.5 arrives exactly.
            event.put("dose", order.getDose());
            event.put("route", order.getRoute());
            event.put("frequency", order.getFrequency());
            event.put("durationDays", order.getDurationDays() == null ? null : order.getDurationDays().toString());
            event.put("quantity", order.getQuantity().stripTrailingZeros().toPlainString());
            event.put("instructions", blankToNull(order.getInstructions()));
            event.put("safetyOverrideReason", order.getOverrideReason());
        }
        if (order.getOrderType() == OrderType.IMAGING) {
            // The clinical question the radiologist reports against.
            event.put("instructions", blankToNull(order.getInstructions()));
        }
        if (order.getOrderType() == OrderType.LABORATORY) {
            event.put("clinicalIndication", order.getClinicalIndication());
            event.put("instructions", blankToNull(order.getInstructions()));
        }
        event.put("priority", order.getPriority().name());
        event.put("orderedBy", p.userId().toString());
        event.put("orderedByName", order.getOrderedByName());
        event.put("orderedAt", order.getOrderedAt().toString());
        outbox.record(ConsultationService.AGGREGATE, encounterId, "OrderPlaced", 2, event);
        return OrderDtos.OrderResponse.from(order, warning);
    }

    @Transactional(readOnly = true)
    @Audited(action = "ORDER_READ", resourceType = "encounter")
    public List<OrderDtos.OrderResponse> of(UUID encounterId) {
        TenantContext.Principal p = Workplace.require();
        EncounterRow encounter = encounters.find(p.organizationId(), p.facilityId(), encounterId)
                .orElseThrow(OrderService::notFound);
        patients.requireVisible(encounter.patientId());
        care.require(encounter.patientId());
        return orders.findByEncounterIdOrderByOrderedAtAsc(encounterId).stream()
                .map(o -> OrderDtos.OrderResponse.from(o, null))
                .toList();
    }

    private static NotFoundException notFound() {
        return new NotFoundException("ENCOUNTER_NOT_FOUND", "No consultation with that identifier here.");
    }

    private static boolean hasPermission(String permission) {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getAuthorities().stream().map(GrantedAuthority::getAuthority)
                .anyMatch(("PERM_" + permission)::equals);
    }

    private static String blankToNull(String value) {
        return isBlank(value) ? null : value.strip();
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
