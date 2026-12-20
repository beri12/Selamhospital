package health.selam.hms.clinical.access;

import health.selam.hms.clinical.access.CareAccessStore.Grant;
import health.selam.hms.common.audit.Audited;
import health.selam.hms.common.error.ConflictException;
import health.selam.hms.common.error.DomainException;
import health.selam.hms.common.error.NotFoundException;
import health.selam.hms.common.outbox.OutboxRecorder;
import health.selam.hms.common.patient.PatientDirectory;
import health.selam.hms.common.tenant.TenantContext;
import health.selam.hms.common.tenant.Workplace;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Break-glass: emergency access to a record outside the care team. Sixty
 * minutes, a written reason, an event for the medical director, and a review.
 * The reason stays here; the event carries only who, whom and when.
 */
@Service
public class BreakGlassService {

    public static final Duration WINDOW = Duration.ofMinutes(60);
    static final String AGGREGATE = "access";

    public record GrantView(UUID id, UUID patientId, UUID facilityId, UUID userId, String userName, String reason,
                            Instant openedAt, Instant expiresAt, String reviewOutcome, String reviewNote,
                            String reviewedByName, Instant reviewedAt) {}

    public record BreakGlassOpened(UUID grantId, UUID organizationId, UUID facilityId, UUID patientId, UUID userId,
                                   String userName, Instant openedAt, Instant expiresAt) {}

    public record BreakGlassReviewed(UUID grantId, UUID organizationId, UUID facilityId, UUID userId, String outcome,
                                     UUID reviewedBy, Instant reviewedAt) {}

    private final CareAccessStore store;
    private final CareAccess access;
    private final PatientDirectory patients;
    private final OutboxRecorder outbox;
    private final Clock clock;

    public BreakGlassService(CareAccessStore store, CareAccess access, PatientDirectory patients,
                             OutboxRecorder outbox, Clock clock) {
        this.store = store;
        this.access = access;
        this.patients = patients;
        this.outbox = outbox;
        this.clock = clock;
    }

    @Transactional
    @Audited(action = "BREAK_GLASS_OPEN", resourceType = "patient")
    public GrantView open(UUID patientId, String reason) {
        TenantContext.Principal p = Workplace.require();
        patients.requireVisible(patientId);
        CareAccess.Status now = access.status(patientId);
        if (now.relationship() != null) {
            throw new ConflictException("IN_CARE_TEAM",
                    "You are already in this patient's care team here; no emergency access is needed.");
        }
        if (now.breakGlassUntil() != null) {
            throw new ConflictException("BREAK_GLASS_OPEN",
                    "The record is already open to you until " + now.breakGlassUntil() + ".");
        }
        Instant at = clock.instant();
        Grant g = new Grant(UUID.randomUUID(), p.organizationId(), p.facilityId(), patientId, p.userId(),
                Workplace.signedInName(), reason.trim(), at, at.plus(WINDOW), null, null, null, null, null);
        store.insert(g);
        outbox.record(AGGREGATE, g.id(), "BreakGlassOpened", 1, new BreakGlassOpened(g.id(), g.organizationId(),
                g.facilityId(), patientId, g.userId(), g.userName(), g.openedAt(), g.expiresAt()),
                g.organizationId(), g.facilityId());
        return view(g);
    }

    @Transactional(readOnly = true)
    public List<GrantView> list(boolean unreviewedOnly) {
        TenantContext.Principal p = TenantContext.require();
        return store.list(p.organizationId(), unreviewedOnly, 200).stream().map(BreakGlassService::view).toList();
    }

    @Transactional
    @Audited(action = "BREAK_GLASS_REVIEW", resourceType = "break_glass")
    public GrantView review(UUID grantId, String outcome, String note) {
        TenantContext.Principal p = TenantContext.require();
        Grant g = store.lock(p.organizationId(), grantId)
                .orElseThrow(() -> new NotFoundException("BREAK_GLASS_NOT_FOUND", "No such emergency access."));
        if (g.reviewedAt() != null) {
            throw new ConflictException("ALREADY_REVIEWED", "This emergency access was reviewed already.");
        }
        if (g.userId().equals(p.userId())) {
            throw new DomainException("OWN_ACCESS", "Someone else must review your own emergency access.",
                    HttpStatus.FORBIDDEN);
        }
        if ("INAPPROPRIATE".equals(outcome) && (note == null || note.isBlank())) {
            throw new DomainException("REVIEW_NOTE_REQUIRED", "Say why the access was not appropriate.",
                    HttpStatus.BAD_REQUEST);
        }
        Instant at = clock.instant();
        String byName = Workplace.signedInName();
        store.review(grantId, p.userId(), byName, at, outcome, note == null || note.isBlank() ? null : note.trim());
        outbox.record(AGGREGATE, g.id(), "BreakGlassReviewed", 1, new BreakGlassReviewed(g.id(), g.organizationId(),
                g.facilityId(), g.userId(), outcome, p.userId(), at), g.organizationId(), g.facilityId());
        return view(store.lock(p.organizationId(), grantId).orElseThrow());
    }

    static GrantView view(Grant g) {
        return new GrantView(g.id(), g.patientId(), g.facilityId(), g.userId(), g.userName(), g.reason(),
                g.openedAt(), g.expiresAt(), g.reviewOutcome(), g.reviewNote(), g.reviewedByName(), g.reviewedAt());
    }
}
