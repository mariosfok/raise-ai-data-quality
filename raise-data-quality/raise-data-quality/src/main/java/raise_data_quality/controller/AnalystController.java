
package raise_data_quality.controller;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.client.RestClientException;

import raise_data_quality.quality.CsvTable;
import raise_data_quality.service.analyst.AnalystChatService;
import raise_data_quality.service.analyst.AnalystSessionService;
import raise_data_quality.service.analyst.PythonAgentClient;
import raise_data_quality.service.analyst.model.AnalystSession;

import java.nio.charset.StandardCharsets;
import java.util.Map;

@RestController
@RequestMapping("/api/ai/analyst")
public class AnalystController {

    private final AnalystSessionService sessionService;
    private final AnalystChatService chatService;
    private final PythonAgentClient pythonAgentClient;

    public AnalystController(
            AnalystSessionService sessionService,
            AnalystChatService chatService,
            PythonAgentClient pythonAgentClient
    ) {
        this.sessionService = sessionService;
        this.chatService = chatService;
        this.pythonAgentClient = pythonAgentClient;
    }

    /**
     * Uploads a CSV and creates a new analyst session.
     * The dataset is also sent to the Python AI Agent.
     */
    @PostMapping(
            value = "/upload",
            consumes = "multipart/form-data"
    )
    public Map<String, Object> upload(
            @RequestParam("dataset") MultipartFile datasetFile
    ) throws Exception {

        if (datasetFile == null || datasetFile.isEmpty()) {
            throw new IllegalArgumentException(
                    "Please upload a CSV file."
            );
        }

        String filename = datasetFile.getOriginalFilename();

        if (filename == null || filename.isBlank()) {
            filename = "dataset.csv";
        }

        if (!filename.toLowerCase().endsWith(".csv")) {
            throw new IllegalArgumentException(
                    "Only CSV files are supported."
            );
        }

        String csvContent = new String(
                datasetFile.getBytes(),
                StandardCharsets.UTF_8
        );

        CsvTable csvTable = CsvTable.parse(csvContent);

        AnalystSession session = sessionService.createSession(
                filename,
                csvTable
        );

        try {
            // Send the actual dataset to the Python AI Agent.
            pythonAgentClient.uploadDataset(
                    session.getSessionId(),
                    filename,
                    csvTable,
                    null
            );

        } catch (RuntimeException error) {

            // Roll back the Java session if Python upload fails.
            sessionService.removeSession(session.getSessionId());

            throw error;
        }

        return Map.of(
                "sessionId", session.getSessionId(),
                "filename", session.getFilename(),
                "rowCount", session.getProfile().rowCount(),
                "columnCount", session.getProfile().columnCount(),
                "message", "Dataset uploaded successfully."
        );
    }

    /**
     * Sends a question about an existing dataset session.
     */
    @PostMapping("/chat")
    public Map<String, Object> chat(
            @RequestBody ChatRequest request
    ) {

        if (request == null
                || request.sessionId() == null
                || request.sessionId().isBlank()) {

            throw new IllegalArgumentException(
                    "Session ID is required."
            );
        }

        if (request.question() == null
                || request.question().isBlank()) {

            throw new IllegalArgumentException(
                    "Question cannot be empty."
            );
        }

        AnalystSession session =
                sessionService.getSession(request.sessionId());

        String answer = chatService.ask(
                session,
                request.question()
        );

        return Map.of(
                "sessionId", session.getSessionId(),
                "question", request.question(),
                "answer", answer,
                "history", session.getHistory()
        );
    }

    /**
     * Deletes an analyst session.
     */
    @DeleteMapping("/session/{sessionId}")
    public ResponseEntity<Void> deleteSession(
            @PathVariable String sessionId
    ) {
        // Remove the Java session.
        sessionService.removeSession(sessionId);

        // Remove the Python dataset.
        pythonAgentClient.deleteDataset(sessionId);

        return ResponseEntity.noContent().build();
    }

    public record ChatRequest(
            String sessionId,
            String question
    ) {}

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, String>> handleBadRequest(
            IllegalArgumentException e
    ) {
        return ResponseEntity
                .badRequest()
                .body(Map.of("error", e.getMessage()));
    }

    @ExceptionHandler({
            IllegalStateException.class,
            RestClientException.class
    })
    public ResponseEntity<Map<String, String>> handleAiError(
            RuntimeException e
    ) {
        return ResponseEntity
                .status(HttpStatus.BAD_GATEWAY)
                .body(Map.of(
                        "error",
                        "The AI server failed or is not reachable: "
                                + e.getMessage()
                ));
    }
}
