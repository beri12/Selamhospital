package health.selam.hms.common.api;

import java.time.Instant;
import java.util.UUID;

/**
 * The single response envelope used by every Selam HMS service.
 * Keeping one shape means a client never has to special case a service.
 */
public record ApiResponse<T>(
        boolean success,
        String message,
        T data,
        ApiError error,
        Instant timestamp,
        String correlationId) {

    public static <T> ApiResponse<T> ok(T data) {
        return ok(data, null);
    }

    public static <T> ApiResponse<T> ok(T data, String message) {
        return new ApiResponse<>(true, message, data, null, Instant.now(), currentCorrelationId());
    }

    public static <T> ApiResponse<T> failed(ApiError error) {
        return new ApiResponse<>(false, null, null, error, Instant.now(), currentCorrelationId());
    }

    private static String currentCorrelationId() {
        String id = org.slf4j.MDC.get("correlationId");
        return id != null ? id : UUID.randomUUID().toString();
    }
}
