package health.selam.hms.pharmacy.formulary;

import health.selam.hms.common.audit.Audited;
import health.selam.hms.common.error.ConflictException;
import health.selam.hms.common.error.DomainException;
import health.selam.hms.common.error.NotFoundException;
import health.selam.hms.common.outbox.OutboxRecorder;
import health.selam.hms.common.tenant.TenantContext;
import health.selam.hms.pharmacy.formulary.FormularyDtos.MedicineRequest;
import health.selam.hms.pharmacy.formulary.FormularyDtos.MedicineView;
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
 * The organisation's formulary, kept by its pharmacists. Every change goes out
 * as MedicineChanged, so the clinical service can refuse a prescription for a
 * medicine that is not listed and check it against the patient's allergies.
 */
@Service
public class FormularyService {

    public static final String AGGREGATE = "medicine";

    private final FormularyStore store;
    private final OutboxRecorder outbox;
    private final Clock clock;

    public FormularyService(FormularyStore store, OutboxRecorder outbox, Clock clock) {
        this.store = store;
        this.outbox = outbox;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<MedicineView> list(boolean activeOnly) {
        return store.all(TenantContext.require().organizationId(), activeOnly);
    }

    @Transactional
    @Audited(action = "MEDICINE_CREATE", resourceType = "medicine")
    public MedicineView create(MedicineRequest m) {
        TenantContext.Principal p = TenantContext.require();
        UUID id = UUID.randomUUID();
        if (!store.insert(id, p.organizationId(), m, p.userId(), now())) {
            throw new ConflictException("MEDICINE_TAKEN", "The code " + m.code() + ", or this medicine in this "
                    + "strength and form, is already in the formulary.");
        }
        return published(p, id);
    }

    @Transactional
    @Audited(action = "MEDICINE_CHANGE", resourceType = "medicine")
    public MedicineView update(UUID id, MedicineRequest m) {
        TenantContext.Principal p = TenantContext.require();
        MedicineView current = store.find(p.organizationId(), id).orElseThrow(() ->
                new NotFoundException("MEDICINE_NOT_FOUND", "No medicine with that identifier."));
        if (!current.code().equals(m.code())) {
            throw new DomainException("MEDICINE_CODE_FIXED", "A medicine keeps its code, because prescriptions "
                    + "refer to it. List a new medicine, and set this one inactive.", HttpStatus.BAD_REQUEST);
        }
        if (m.version() == null) {
            throw new DomainException("VERSION_REQUIRED", "Send the version of the medicine you changed.",
                    HttpStatus.BAD_REQUEST);
        }
        if (!store.update(id, p.organizationId(), m, m.version(), p.userId(), now())) {
            throw new ConflictException("MEDICINE_CHANGED", "Someone changed this medicine after you opened it, or "
                    + "the change would duplicate another listing. Reload it and make your change again.");
        }
        return published(p, id);
    }

    private MedicineView published(TenantContext.Principal p, UUID id) {
        MedicineView m = store.find(p.organizationId(), id).orElseThrow();
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("medicineId", m.id().toString());
        event.put("organizationId", p.organizationId().toString());
        event.put("code", m.code());
        event.put("name", m.displayName());
        event.put("unitOfIssue", m.unitOfIssue());
        event.put("drugClass", m.drugClass());
        event.put("controlled", m.controlled());
        event.put("active", m.active());
        event.put("version", m.version());
        outbox.record(AGGREGATE, m.id(), "MedicineChanged", 1, event, p.organizationId(), null);
        return m;
    }

    private Instant now() {
        return Instant.now(clock).truncatedTo(ChronoUnit.MICROS);
    }
}
