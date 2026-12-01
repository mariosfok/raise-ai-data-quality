package raise_data_quality.dto;

/**
 * Standard JSON error contract returned by Spring Boot controllers.
 * Keeps the "error" field for frontend compatibility while adding
 * machine-readable metadata (code, source, retryable).
 */
public record ApiErrorResponse(
        String code,
        String error,
        String source,
        boolean retryable
) {}
