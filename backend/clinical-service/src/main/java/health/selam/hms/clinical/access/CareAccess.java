package health.selam.hms.clinical.access;

import health.selam.hms.common.audit.AuditEvent;
import health.selam.hms.common.audit.AuditSink;
import health.selam.hms.common.error.DomainException;
import health.selam.hms.common.tenant.TenantContext;
import health.selam.hms.common.tenant.Workplace;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * The third check before a clinical read: is the user in this patient's care
 * team at this facility, or have they opened the record in an emergency.
 *
 * The care team at a facility, for a patient, is:
 * <ul>
 *   <li>every clinician working there while the patient is attending: a queue
 *       ticket waiting, called or in the room, or closed in the last
 *       {@link #ATTENDING_AFTER} hours (outpatient care is a team at the clinic);</li>
 *   <li>every clinician working there while the patient is admitted, or for
 *       {@link #ATTENDING_AFTER} hours after discharge (the ward team);</li>
 *   <li>the doctor of an open consultation, or one started in the last
 *       {@link #RECENT} days;</li>
 *   <li>whoever triaged the patient, or wrote in one of their consultations,
 *       in the last {@link #RECENT} days.</li>
 * </ul>
 * Anyone else must break glass: a written reason, sixty minutes, every read
 * audited as break-glass, and a review by a medical director.
 */
@Component
public class CareAccess {

    public static final Duration ATTENDING_AFTER = Duration.ofHours(12);
    public static final Duration RECENT = Duration.ofDays(30);

    /** How the user may read the record now: as one of the team, by break-glass until a time, or not at all. */
    public record Status(String relationship, Instant breakGlassUntil) {
        public boolean allowed() {
            return relationship != null || breakGlassUntil != null;
        }
    }

    private final CareAccessStore store;
    private final AuditSink audit;
    private final Clock clock;

    public CareAccess(CareAccessStore store, AuditSink audit, Clock clock) {
        this.store = store;
        this.audit = audit;
        this.clock = clock;
    }

    public Status status(UUID patientId) {
        TenantContext.Principal p = Workplace.require();
        Instant now = clock.instant();
        Optional<String> basis = store.relationship(p.organizationId(), p.facilityId(), patientId, p.userId(),
                now.minus(ATTENDING_AFTER), now.minus(RECENT));
        if (basis.isPresent()) {
            return new Status(basis.get(), null);
        }
        return store.activeGrant(p.organizationId(), p.facilityId(), patientId, p.userId(), now)
                .map(g -> new Status(null, g.expiresAt()))
                .orElse(new Status(null, null));
    }

    /**
     * Refuses unless the user may read this patient's record. A read allowed
     * only by break-glass is recorded as such, every time.
     */
    public void require(UUID patientId) {
        Status s = status(patientId);
        if (s.relationship() != null) {
            return;
        }
        TenantContext.Principal p = Workplace.require();
        if (s.breakGlassUntil() != null) {
            audit.accept(new AuditEvent(UUID.randomUUID(), p.userId(), p.organizationId(), p.facilityId(),
                    "BREAK_GLASS_READ", "patient", patientId.toString(), "emergency", true, "clinical-service",
                    MDC.get("correlationId"), null, null, clock.instant(), AuditEvent.SUCCEEDED));
            return;
        }
        audit.accept(new AuditEvent(UUID.randomUUID(), p.userId(), p.organizationId(), p.facilityId(),
                "CARE_RELATIONSHIP_REFUSED", "patient", patientId.toString(), "treatment", false,
                "clinical-service", MDC.get("correlationId"), null, null, clock.instant(), AuditEvent.DENIED));
        throw new DomainException("CARE_RELATIONSHIP_REQUIRED",
                "You are not in this patient's care team here. In an emergency, open the record with a reason "
                        + "(break glass); it is reviewed.", HttpStatus.FORBIDDEN);
    }
}
