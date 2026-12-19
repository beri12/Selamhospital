package health.selam.hms.laboratory.service;

import health.selam.hms.common.audit.Audited;
import health.selam.hms.common.error.ConflictException;
import health.selam.hms.common.error.NotFoundException;
import health.selam.hms.common.outbox.OutboxRecorder;
import health.selam.hms.common.tenant.TenantContext;
import health.selam.hms.laboratory.domain.LabOrder;
import health.selam.hms.laboratory.domain.LabResult;
import health.selam.hms.laboratory.domain.LabSample;
import health.selam.hms.laboratory.domain.ReferenceRanges;
import health.selam.hms.laboratory.repository.LabRepositories.LabOrderRepository;
import health.selam.hms.laboratory.repository.LabRepositories.LabResultRepository;
import health.selam.hms.laboratory.repository.LabRepositories.LabSampleRepository;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class LaboratoryService {

    private static final Logger log = LoggerFactory.getLogger(LaboratoryService.class);
    private static final String AGGREGATE = "laboratory";

    private final LabOrderRepository orders;
    private final LabSampleRepository samples;
    private final LabResultRepository results;
    private final BarcodeGenerator barcodes;
    private final OutboxRecorder outbox;

    public LaboratoryService(LabOrderRepository orders, LabSampleRepository samples,
                             LabResultRepository results, BarcodeGenerator barcodes, OutboxRecorder outbox) {
        this.orders = orders;
        this.samples = samples;
        this.results = results;
        this.barcodes = barcodes;
        this.outbox = outbox;
    }

    /** Called by the consumer that listens for OrderPlaced with type LABORATORY. */
    @Transactional
    public LabOrder acceptClinicalOrder(UUID organizationId, UUID facilityId, UUID patientId, UUID encounterId,
                                        UUID clinicalOrderId, UUID clinicianId, String code, String name,
                                        String priority) {
        LabOrder order = LabOrder.fromClinicalOrder(UUID.randomUUID(), organizationId, facilityId, patientId,
                encounterId, clinicalOrderId, clinicianId, code, name, priority);
        orders.save(order);

        LabSample sample = new LabSample(UUID.randomUUID(), order.getId(), organizationId,
                barcodes.next("SMP"), sampleTypeFor(code));
        samples.save(sample);

        log.info("Laboratory order {} accepted with sample {}", order.getId(), sample.getBarcode());
        return order;
    }

    @Transactional
    @Audited(action = "SAMPLE_COLLECT", resourceType = "lab_sample")
    public LabSample collect(String barcode) {
        TenantContext.Principal p = TenantContext.require();
        LabSample sample = samples.findByBarcodeAndOrganizationId(barcode, p.organizationId())
                .orElseThrow(() -> new NotFoundException("SAMPLE_NOT_FOUND",
                        "That barcode does not match a sample in this organisation."));
        if (!"LABELLED".equals(sample.getStatus())) {
            throw new ConflictException("SAMPLE_ALREADY_COLLECTED",
                    "This sample was already marked as " + sample.getStatus().toLowerCase() + ".");
        }
        sample.collect(p.userId());
        LabOrder order = requireOrder(sample.getLabOrderId());
        order.markCollected();
        outbox.record(AGGREGATE, order.getId(), "LabSampleCollected", 1, Map.of(
                "eventType", "LabSampleCollected",
                "labOrderId", order.getId().toString(),
                "patientId", order.getPatientId().toString(),
                "barcode", sample.getBarcode()));
        return sample;
    }

    @Transactional
    public LabResult enterResult(UUID labOrderId, String analyteCode, String analyteName,
                                 BigDecimal value, String textValue, String unit, String source) {
        TenantContext.Principal p = TenantContext.require();
        LabOrder order = requireOrder(labOrderId);
        BigDecimal[] reference = ReferenceRanges.adultReferenceFor(analyteCode);
        LabResult result = new LabResult(UUID.randomUUID(), labOrderId, p.organizationId(), analyteCode,
                analyteName, value, textValue, unit,
                reference == null ? null : reference[0],
                reference == null ? null : reference[1],
                p.userId(), source);
        results.save(result);
        order.markResulted();

        if (result.isPanic()) {
            log.warn("Panic value {} {} on order {} for patient {}", analyteCode, value, labOrderId,
                    order.getPatientId());
            outbox.record(AGGREGATE, labOrderId, "LabPanicValueDetected", 1, Map.of(
                    "eventType", "LabPanicValueDetected",
                    "labOrderId", labOrderId.toString(),
                    "patientId", order.getPatientId().toString(),
                    "orderingClinicianId", order.getOrderingClinicianId().toString(),
                    "analyteCode", analyteCode,
                    "flag", result.getAbnormalFlag()));
        }
        return result;
    }

    @Transactional
    public LabResult recordCriticalCall(UUID resultId, String toWhom) {
        LabResult result = requireResult(resultId);
        result.recordCriticalCall(toWhom);
        return result;
    }

    /**
     * Verification releases the result to the clinician. A panic value needs the
     * call recorded first and a second pair of eyes, both enforced in the
     * aggregate rather than in the controller.
     */
    @Transactional
    @Audited(action = "RESULT_VERIFY", resourceType = "lab_result")
    public LabResult verify(UUID resultId) {
        TenantContext.Principal p = TenantContext.require();
        LabResult result = requireResult(resultId);
        try {
            result.verify(p.userId());
        } catch (IllegalStateException e) {
            throw new ConflictException("VERIFICATION_BLOCKED", e.getMessage());
        }
        LabOrder order = requireOrder(result.getLabOrderId());
        order.markReleased();
        outbox.record(AGGREGATE, order.getId(), "LabResultVerified", 1, Map.of(
                "eventType", "LabResultVerified",
                "labOrderId", order.getId().toString(),
                "encounterId", order.getEncounterId().toString(),
                "patientId", order.getPatientId().toString(),
                "analyteCode", result.getAnalyteCode(),
                "abnormalFlag", String.valueOf(result.getAbnormalFlag())));
        return result;
    }

    @Transactional(readOnly = true)
    public List<LabResult> resultsFor(UUID labOrderId) {
        requireOrder(labOrderId);
        return results.findByLabOrderId(labOrderId);
    }

    private LabOrder requireOrder(UUID id) {
        return orders.findByIdAndOrganizationId(id, TenantContext.organizationId())
                .orElseThrow(() -> new NotFoundException("LAB_ORDER_NOT_FOUND", "No laboratory order with that identifier."));
    }

    private LabResult requireResult(UUID id) {
        return results.findByIdAndOrganizationId(id, TenantContext.organizationId())
                .orElseThrow(() -> new NotFoundException("LAB_RESULT_NOT_FOUND", "No result with that identifier."));
    }

    private String sampleTypeFor(String panelCode) {
        return switch (panelCode == null ? "" : panelCode.toUpperCase()) {
            case "FBC", "ESR" -> "EDTA whole blood";
            case "UE", "LFT", "GLU", "LIPID" -> "Serum";
            case "COAG" -> "Citrate plasma";
            case "URINE" -> "Urine";
            case "CULTURE" -> "Blood culture bottle";
            default -> "Serum";
        };
    }
}
