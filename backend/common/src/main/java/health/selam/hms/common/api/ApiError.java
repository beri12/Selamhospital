package health.selam.hms.common.api;

import java.util.List;

/** Error payload. The code is stable and machine readable, the message is for people. */
public record ApiError(String code, String message, List<FieldError> details) {

    public record FieldError(String field, String message) {}

    public static ApiError of(String code, String message) {
        return new ApiError(code, message, List.of());
    }

    public static ApiError of(String code, String message, List<FieldError> details) {
        return new ApiError(code, message, details);
    }
}
