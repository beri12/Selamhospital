package health.selam.hms.common.error;

import org.springframework.http.HttpStatus;

/** The caller could not be authenticated: bad credentials, an expired or revoked token. */
public class UnauthorizedException extends DomainException {

    public UnauthorizedException(String code, String message) {
        super(code, message, HttpStatus.UNAUTHORIZED);
    }
}
