package raise_data_quality.controller;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import raise_data_quality.dto.ApiErrorResponse;

/**
 * Handles cross-cutting API exceptions so all controllers return a consistent JSON error format.
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private final int maxUploadMb;

    public GlobalExceptionHandler(
            @Value("${app.upload.max-mb:20}") int maxUploadMb
    ) {
        this.maxUploadMb = maxUploadMb;
    }

    // Translate Spring's multipart size limit error into a structured HTTP 413 response
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<ApiErrorResponse> handleMaxUploadSize(MaxUploadSizeExceededException error) {
        return ResponseEntity
                .status(413)
                .body(new ApiErrorResponse(
                        "PAYLOAD_TOO_LARGE",
                        "Uploaded file exceeds the maximum allowed size of " + maxUploadMb + " MB.",
                        "spring-boot",
                        false
                ));
    }
}
