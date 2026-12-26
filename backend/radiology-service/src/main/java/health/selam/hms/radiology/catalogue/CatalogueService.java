package health.selam.hms.radiology.catalogue;

import health.selam.hms.common.audit.Audited;
import health.selam.hms.common.error.ConflictException;
import health.selam.hms.common.error.DomainException;
import health.selam.hms.common.error.NotFoundException;
import health.selam.hms.common.outbox.OutboxRecorder;
import health.selam.hms.common.tenant.TenantContext;
import health.selam.hms.radiology.RadiologyRules;
import health.selam.hms.radiology.catalogue.CatalogueDtos.ProcedureRequest;
import health.selam.hms.radiology.catalogue.CatalogueDtos.ProcedureView;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The examinations the organisation's radiology department offers. Every
 * change goes out as ImagingProcedureChanged on selam.imaging-procedure, so the
 * clinical service can refuse an order for an examination not offered.
 */
@Service
public class CatalogueService {

    public static final String AGGREGATE = "imaging-procedure";

    private final CatalogueStore store;
    private final OutboxRecorder outbox;
    private final Clock clock;

    public CatalogueService(CatalogueStore store, OutboxRecorder outbox, Clock clock) {
        this.store = store;
        this.outbox = outbox;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<ProcedureView> list(boolean activeOnly) {
        return store.all(TenantContext.require().organizationId(), activeOnly);
    }

    @Transactional(readOnly = true)
    public ProcedureView get(UUID id) {
        return store.find(TenantContext.require().organizationId(), id).orElseThrow(CatalogueService::notFound);
    }

    @Transactional
    @Audited(action = "IMAGING_PROCEDURE_CREATE", resourceType = "imaging_procedure")
    public ProcedureView create(ProcedureRequest r) {
        TenantContext.Principal p = TenantContext.require();
        check(r);
        UUID id = UUID.randomUUID();
        if (!store.insert(id, p.organizationId(), r, p.userId(), now())) {
            throw new ConflictException("PROCEDURE_CODE_TAKEN",
                    "There is already an examination with the code " + r.code() + ".");
        }
        return published(p, id);
    }

    @Transactional
    @Audited(action = "IMAGING_PROCEDURE_CHANGE", resourceType = "imaging_procedure")
    public ProcedureView update(UUID id, ProcedureRequest r) {
        TenantContext.Principal p = TenantContext.require();
        ProcedureView current = store.find(p.organizationId(), id).orElseThrow(CatalogueService::notFound);
        if (!current.code().equals(r.code())) {
            throw invalid("PROCEDURE_CODE_FIXED", "An examination keeps its code, because orders refer to it. "
                    + "Make a new one, and set this one inactive.");
        }
        if (r.version() == null) {
            throw invalid("VERSION_REQUIRED", "Say which version of the examination this change was made from.");
        }
        check(r);
        if (!store.update(p.organizationId(), id, r, r.version(), p.userId(), now())) {
            throw new ConflictException("PROCEDURE_CHANGED",
                    "Someone else changed this examination since you opened it. Open it again.");
        }
        return published(p, id);
    }

    private ProcedureView published(TenantContext.Principal p, UUID id) {
        ProcedureView v = store.find(p.organizationId(), id).orElseThrow();
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("procedureId", v.id().toString());
        event.put("organizationId", p.organizationId().toString());
        event.put("code", v.code());
        event.put("name", v.name());
        event.put("modality", v.modality());
        event.put("contrast", v.contrast());
        event.put("active", v.active());
        event.put("version", v.version());
        outbox.record(AGGREGATE, v.id(), "ImagingProcedureChanged", 1, event, p.organizationId(), null);
        return v;
    }

    private static void check(ProcedureRequest r) {
        if (!RadiologyRules.MODALITIES.contains(r.modality())) {
            throw invalid("MODALITY_UNKNOWN", "The modality is a DICOM modality code: "
                    + String.join(", ", RadiologyRules.MODALITIES.stream().sorted().toList()) + ".");
        }
    }

    private Instant now() {
        return Instant.now(clock).truncatedTo(ChronoUnit.MICROS);
    }

    private static NotFoundException notFound() {
        return new NotFoundException("PROCEDURE_NOT_FOUND", "No imaging examination with that identifier.");
    }

    private static DomainException invalid(String code, String message) {
        return new DomainException(code, message, HttpStatus.BAD_REQUEST);
    }
}
