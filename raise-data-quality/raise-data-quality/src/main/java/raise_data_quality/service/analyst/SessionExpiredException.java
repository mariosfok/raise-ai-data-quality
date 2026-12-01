package raise_data_quality.service.analyst;

/**
 * Thrown when an analysis session does not exist or has expired in Spring Boot
 * (or could not be recovered in Python). Maps to HTTP 410 Gone (SESSION_EXPIRED).
 */
public class SessionExpiredException extends RuntimeException {

    public SessionExpiredException(String message) {
        super(message);
    }

    public SessionExpiredException(String message, Throwable cause) {
        super(message, cause);
    }
}
