package health.selam.hms.common.error;

import org.springframework.http.HttpStatus;

/** Base class for business failures that map to a predictable HTTP status and error code. */
public class DomainException extends RuntimeException {

    private final String code;
    private final HttpStatus status;

    public DomainException(String code, String message, HttpStatus status) {
        super(message);
        this.code = code;
        this.status = status;
    }

    public String getCode() {
        return code;
    }

    public HttpStatus getStatus() {
        return status;
    }
}
