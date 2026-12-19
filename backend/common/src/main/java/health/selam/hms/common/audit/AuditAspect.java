package health.selam.hms.common.audit;

import health.selam.hms.common.tenant.TenantContext;
import java.time.Instant;
import java.util.UUID;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;
import health.selam.hms.common.error.AccessDeniedDomainException;
import health.selam.hms.common.error.DomainException;
import org.springframework.http.HttpStatus;

/**
 * Writes an audit row for any annotated method. The audit write happens even
 * when the method throws, because an attempted access is itself worth knowing.
 *
 * The aspect runs outside the method's transaction, so by the time the row is
 * written the change has committed or rolled back. The recorded outcome is then
 * what really happened, and the row's own write never holds a second database
 * connection while the business transaction still holds the first.
 */
@Aspect
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 100)
public class AuditAspect {

    private final AuditSink sink;
    private final String application;

    public AuditAspect(AuditSink sink, @Value("${spring.application.name:selam-hms}") String application) {
        this.sink = sink;
        this.application = application;
    }

    @Around("@annotation(health.selam.hms.common.audit.Audited)")
    public Object record(ProceedingJoinPoint point) throws Throwable {
        MethodSignature signature = (MethodSignature) point.getSignature();
        Audited annotation = signature.getMethod().getAnnotation(Audited.class);
        String resourceId = resourceId(point.getArgs());
        Object result;
        try {
            result = point.proceed();
        } catch (Throwable failure) {
            try {
                write(annotation, resourceId, outcomeOf(failure));
            } catch (RuntimeException auditFailure) {
                failure.addSuppressed(auditFailure);
            }
            throw failure;
        }
        write(annotation, resourceId == null ? idOf(result) : resourceId, AuditEvent.SUCCEEDED);
        return result;
    }

    private void write(Audited annotation, String resourceId, String outcome) {
        TenantContext.Principal p = TenantContext.require();
        sink.accept(new AuditEvent(
                UUID.randomUUID(), p.userId(), p.organizationId(), p.facilityId(),
                annotation.action(), annotation.resourceType(), resourceId,
                "treatment", p.breakGlass(), application,
                MDC.get("correlationId"), null, null, Instant.now(), outcome));
    }

    /** Refused by authorisation, whichever way it was refused, or failed for any other reason. */
    static String outcomeOf(Throwable failure) {
        boolean denied = failure instanceof AccessDeniedDomainException
                || failure instanceof AccessDeniedException
                || (failure instanceof DomainException d && d.getStatus() == HttpStatus.FORBIDDEN);
        return denied ? AuditEvent.DENIED : AuditEvent.FAILED;
    }

    /**
     * The first argument names the resource only when it is an identifier. A
     * request body is never written here: for a registration it would copy the
     * patient's name and details into the audit trail.
     */
    static String resourceId(Object[] args) {
        if (args.length == 0 || args[0] == null) {
            return null;
        }
        Object first = args[0];
        return first instanceof UUID || first instanceof Number ? String.valueOf(first) : null;
    }

    /** For a create, the identifier of what was created, read from an id() or getId() accessor. */
    static String idOf(Object result) {
        if (result == null) {
            return null;
        }
        for (String accessor : new String[] {"id", "getId"}) {
            try {
                Object value = result.getClass().getMethod(accessor).invoke(result);
                if (value instanceof UUID) {
                    return value.toString();
                }
            } catch (ReflectiveOperationException | RuntimeException ignored) {
                // No such accessor; try the next.
            }
        }
        return null;
    }
}
