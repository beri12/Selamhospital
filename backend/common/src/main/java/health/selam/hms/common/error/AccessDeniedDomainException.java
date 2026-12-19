package health.selam.hms.common.error;

import org.springframework.http.HttpStatus;

/** Raised when role, facility or care relationship does not permit the action. */
public class AccessDeniedDomainException extends DomainException {

    public AccessDeniedDomainException(String message) {
        super("ACCESS_DENIED", message, HttpStatus.FORBIDDEN);
    }
}
