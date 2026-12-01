package raise_data_quality.controller;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonProperty;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.RestClientException;
import org.springframework.web.multipart.MultipartFile;

import raise_data_quality.dto.ApiErrorResponse;
import raise_data_quality.service.AiAgentService;
import raise_data_quality.service.analyst.PythonAgentClient;
import raise_data_quality.service.analyst.PythonAgentException;
import raise_data_quality.service.analyst.SessionExpiredException;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/ai/agent")
public class AiAgentController {

    private final AiAgentService aiAgentService;

    public AiAgentController(AiAgentService aiAgentService) {
        this.aiAgentService = aiAgentService;
    }

    // --------------------------------------------------
    // UPLOAD DATASET + OPTIONAL METADATA + OPTIONAL SCHEMA/MADMP
    // --------------------------------------------------

    @PostMapping(
            value = "/upload",
            consumes = MediaType.MULTIPART_FORM_DATA_VALUE
    )
    public Map<String, Object> uploadDataset(
            @RequestParam("dataset") MultipartFile dataset,
            @RequestParam(value = "metadata", required = false) MultipartFile metadata,
            @RequestParam(value = "madmp", required = false) MultipartFile madmp
    ) {
        return aiAgentService.uploadDataset(dataset, metadata, madmp);
    }

    // --------------------------------------------------
    // AUTONOMOUS DATA QUALITY ASSESSMENT
    // --------------------------------------------------

    @PostMapping("/assess/{sessionId}")
    public PythonAgentClient.AgentAssessResponse assessDataset(@PathVariable String sessionId) {
        return aiAgentService.assess(sessionId);
    }

    // --------------------------------------------------
    // CHAT WITH AI AGENT
    // --------------------------------------------------

    @PostMapping("/chat")
    public Map<String, Object> chat(@RequestBody ChatRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("Request body is required.");
        }

        // Conversation history is managed server-side in AnalystSession
        return aiAgentService.ask(
                request.sessionId(),
                request.question()
        );
    }

    // --------------------------------------------------
    // DATASET PREVIEW (FOR UI TABLE HIGHLIGHTING)
    // --------------------------------------------------

    @GetMapping("/datasets/{sessionId}/preview")
    public Map<String, Object> previewDataset(
            @PathVariable String sessionId,
            @RequestParam(value = "limit", defaultValue = "100") int limit
    ) {
        return aiAgentService.getDatasetPreview(sessionId, limit);
    }

    // --------------------------------------------------
    // SESSION LIST & STATUS
    // --------------------------------------------------

    @GetMapping("/sessions")
    public List<Map<String, Object>> listSessions() {
        return aiAgentService.listSessions();
    }

    @GetMapping("/datasets/{sessionId}/status")
    public Map<String, Object> sessionStatus(@PathVariable String sessionId) {
        return aiAgentService.getSessionStatus(sessionId);
    }

    // --------------------------------------------------
    // DELETE DATASET
    // --------------------------------------------------

    @DeleteMapping("/datasets/{sessionId}")
    public Map<String, Object> deleteDataset(@PathVariable String sessionId) {
        return aiAgentService.deleteDataset(sessionId);
    }

    // --------------------------------------------------
    // ERROR HANDLING
    // --------------------------------------------------

    @ExceptionHandler(SessionExpiredException.class)
    public ResponseEntity<ApiErrorResponse> sessionExpired(SessionExpiredException error) {
        return ResponseEntity
                .status(HttpStatus.GONE)
                .body(new ApiErrorResponse(
                        "SESSION_EXPIRED",
                        error.getMessage(),
                        "spring-boot",
                        false
                ));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ApiErrorResponse> badRequest(IllegalArgumentException error) {
        return ResponseEntity
                .badRequest()
                .body(new ApiErrorResponse(
                        "INVALID_REQUEST",
                        error.getMessage(),
                        "spring-boot",
                        false
                ));
    }

    @ExceptionHandler(PythonAgentException.class)
    public ResponseEntity<ApiErrorResponse> pythonAgentError(PythonAgentException error) {
        // Propagate the exact HTTP status and structured error contract from PythonAgentClient
        return ResponseEntity
                .status(error.getHttpStatus())
                .body(new ApiErrorResponse(
                        error.getErrorCode(),
                        error.getMessage(),
                        error.getSource(),
                        error.isRetryable()
                ));
    }

    @ExceptionHandler({
            IllegalStateException.class,
            RestClientException.class
    })
    public ResponseEntity<ApiErrorResponse> aiError(Exception error) {
        return ResponseEntity
                .status(HttpStatus.BAD_GATEWAY)
                .body(new ApiErrorResponse(
                        "AI_AGENT_ERROR",
                        "Python AI Agent failed: " + error.getMessage(),
                        "spring-boot",
                        true
                ));
    }

    // --------------------------------------------------
    // REQUEST MODELS
    // --------------------------------------------------

    public record ChatRequest(
            @JsonProperty("sessionId")
            @JsonAlias("session_id")
            String sessionId,

            String question
    ) {}
}
