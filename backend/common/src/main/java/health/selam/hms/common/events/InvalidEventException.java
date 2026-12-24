package health.selam.hms.common.events;

/** An event that will never be readable. It goes to the dead letter topic, unchanged, with this message. */
public class InvalidEventException extends RuntimeException {

    public InvalidEventException(String message) {
        super(message);
    }

    public InvalidEventException(String message, Throwable cause) {
        super(message, cause);
    }
}
