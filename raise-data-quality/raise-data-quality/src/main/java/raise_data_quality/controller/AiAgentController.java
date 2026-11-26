package raise_data_quality.controller;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonProperty;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.RestClientException;
import org.springframework.web.multipart.MultipartFile;

import raise_data_quality.service.AiAgentService;
import raise_data_quality.service.analyst.model.ChatMessage;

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
    public Map<String, Object> assessDataset(
            @PathVariable String sessionId,
            @RequestParam(value = "includeJavaHints", defaultValue = "true") boolean includeJavaHints
    ) {
        return aiAgentService.assess(sessionId, includeJavaHints);
    }

    // --------------------------------------------------
    // CHAT WITH AI AGENT
    // --------------------------------------------------

    @PostMapping("/chat")
    public Map<String, Object> chat(@RequestBody ChatRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("Request body is required.");
        }

        return aiAgentService.ask(
                request.sessionId(),
                request.question(),
                request.history()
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
    // DELETE DATASET
    // --------------------------------------------------

    @DeleteMapping("/datasets/{sessionId}")
    public Map<String, Object> deleteDataset(@PathVariable String sessionId) {
        return aiAgentService.deleteDataset(sessionId);
    }

    // --------------------------------------------------
    // ERROR HANDLING
    // --------------------------------------------------

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, String>> badRequest(IllegalArgumentException error) {
        return ResponseEntity
                .badRequest()
                .body(Map.of("error", error.getMessage()));
    }

    @ExceptionHandler({
            IllegalStateException.class,
            RestClientException.class
    })
    public ResponseEntity<Map<String, String>> aiError(Exception error) {
        return ResponseEntity
                .status(HttpStatus.BAD_GATEWAY)
                .body(Map.of("error", "Python AI Agent failed: " + error.getMessage()));
    }

    // --------------------------------------------------
    // REQUEST MODELS
    // --------------------------------------------------

    public record ChatRequest(
            @JsonProperty("sessionId")
            @JsonAlias("session_id")
            String sessionId,

            String question,

            List<ChatMessage> history
    ) {}
}
