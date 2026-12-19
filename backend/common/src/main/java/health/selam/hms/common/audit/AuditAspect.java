package health.selam.hms.common.audit;

import health.selam.hms.common.tenant.TenantContext;
import java.time.Instant;
import java.util.UUID;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;

/**
 * Writes an audit row for any annotated method. The audit write happens even
 * when the method throws, because an attempted access is itself worth knowing.
 */
@Aspect
@Component
public class AuditAspect {

    private final AuditSink sink;

    public AuditAspect(AuditSink sink) {
        this.sink = sink;
    }

    @Around("@annotation(health.selam.hms.common.audit.Audited)")
    public Object record(ProceedingJoinPoint point) throws Throwable {
        MethodSignature signature = (MethodSignature) point.getSignature();
        Audited annotation = signature.getMethod().getAnnotation(Audited.class);
        String resourceId = resourceId(point.getArgs());
        Object result = null;
        try {
            result = point.proceed();
            return result;
        } finally {
            if (resourceId == null) {
                resourceId = idOf(result);
            }
            TenantContext.Principal p = TenantContext.require();
            sink.accept(new AuditEvent(
                    UUID.randomUUID(), p.userId(), p.organizationId(), p.facilityId(),
                    annotation.action(), annotation.resourceType(), resourceId,
                    "treatment", p.breakGlass(), "selam-hms",
                    MDC.get("correlationId"), null, null, Instant.now()));
        }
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
