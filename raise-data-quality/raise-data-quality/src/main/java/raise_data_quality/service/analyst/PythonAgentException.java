package raise_data_quality.service.analyst;

import org.springframework.http.HttpStatus;

/**
 * Domain exception representing a failed communication or HTTP error
 * returned by the Python AI Agent service.
 */
public class PythonAgentException extends RuntimeException {

    private final HttpStatus httpStatus;
    private final String errorCode;
    private final String source;
    private final boolean retryable;

    public PythonAgentException(
            HttpStatus httpStatus,
            String errorCode,
            String message,
            String source,
            boolean retryable,
            Throwable cause
    ) {
        super(message, cause);
        this.httpStatus = httpStatus;
        this.errorCode = errorCode;
        this.source = source;
        this.retryable = retryable;
    }

    public HttpStatus getHttpStatus() {
        return httpStatus;
    }

    public String getErrorCode() {
        return errorCode;
    }

    public String getSource() {
        return source;
    }

    public boolean isRetryable() {
        return retryable;
    }
}
