package health.selam.hms.audit.consumer;

/**
 * A message on the audit topic that cannot be stored as it is. It is never
 * altered or dropped: it goes to the dead letter topic, where it can be read and
 * replayed once the sender is fixed.
 */
public class InvalidAuditMessage extends RuntimeException {

    public InvalidAuditMessage(String message) {
        super(message);
    }

    public InvalidAuditMessage(String message, Throwable cause) {
        super(message, cause);
    }
}
