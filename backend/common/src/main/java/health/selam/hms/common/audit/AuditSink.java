package health.selam.hms.common.audit;

/** Where audit rows go. The default implementation publishes to the audit topic. */
public interface AuditSink {

    void accept(AuditEvent event);
}
