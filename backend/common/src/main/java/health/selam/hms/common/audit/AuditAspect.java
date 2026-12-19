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
        String resourceId = point.getArgs().length > 0 && point.getArgs()[0] != null
                ? String.valueOf(point.getArgs()[0]) : null;
        try {
            return point.proceed();
        } finally {
            TenantContext.Principal p = TenantContext.require();
            sink.accept(new AuditEvent(
                    UUID.randomUUID(), p.userId(), p.organizationId(), p.facilityId(),
                    annotation.action(), annotation.resourceType(), resourceId,
                    "treatment", p.breakGlass(), "selam-hms",
                    MDC.get("correlationId"), null, null, Instant.now()));
        }
    }
}
