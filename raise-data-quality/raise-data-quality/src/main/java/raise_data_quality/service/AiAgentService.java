package raise_data_quality.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import raise_data_quality.service.analyst.AnalystSessionService;
import raise_data_quality.service.analyst.DatasetStorageService;
import raise_data_quality.service.analyst.PythonAgentClient;
import raise_data_quality.service.analyst.PythonAgentException;
import raise_data_quality.service.analyst.SessionExpiredException;
import raise_data_quality.service.analyst.model.AnalystSession;
import raise_data_quality.service.analyst.model.ChatMessage;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

@Service
public class AiAgentService {

    private static final Logger log = LoggerFactory.getLogger(AiAgentService.class);

    private final PythonAgentClient pythonAgentClient;
    private final AnalystSessionService sessionService;
    private final DatasetStorageService storageService;
    private final ObjectMapper objectMapper;

    public AiAgentService(
            PythonAgentClient pythonAgentClient,
            AnalystSessionService sessionService,
            DatasetStorageService storageService,
            ObjectMapper objectMapper
    ) {
        this.pythonAgentClient = pythonAgentClient;
        this.sessionService = sessionService;
        this.storageService = storageService;
        this.objectMapper = objectMapper;
    }

    // --------------------------------------------------
    // UPLOAD DATASET + OPTIONAL METADATA + OPTIONAL SCHEMA/MADMP
    // --------------------------------------------------

    public Map<String, Object> uploadDataset(
            MultipartFile file,
            MultipartFile metadataFile,
            MultipartFile madmpFile
    ) {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("Dataset file is required.");
        }

        String filename = file.getOriginalFilename();
        if (filename == null || filename.isBlank()) {
            throw new IllegalArgumentException("Dataset filename is required.");
        }
        if (!filename.toLowerCase().endsWith(".csv")) {
            throw new IllegalArgumentException("Only CSV files are supported.");
        }

        try (var csvStream = file.getInputStream()) {
            Map<String, Object> metadata = parseJsonObject(metadataFile, "Metadata");
            Map<String, Object> schemaDefinition = parseJsonObject(madmpFile, "Schema/maDMP");

            // Stream raw CSV directly to disk and profile in streaming mode (no byte[] in Java RAM)
            AnalystSession session = sessionService.createSession(
                    filename,
                    csvStream,
                    metadata,
                    schemaDefinition
            );

            try {
                // Stream raw CSV file directly to Python via multipart/form-data
                pythonAgentClient.uploadDatasetFile(
                        session.getSessionId(),
                        filename,
                        session.getCsvPath(),
                        metadata,
                        schemaDefinition
                );
                session.markReady();
                sessionService.saveState(session);
            } catch (RuntimeException error) {
                sessionService.removeSession(session.getSessionId());
                throw error;
            }

            Map<String, Object> response = new LinkedHashMap<>();
            response.put("message", "Dataset uploaded successfully.");
            response.put("sessionId", session.getSessionId());
            response.put("status", session.getStatus().name());
            response.put("filename", filename);
            response.put("rowCount", session.getProfile().rowCount());
            response.put("columnCount", session.getProfile().columnCount());
            response.put("metadataUploaded", metadata != null);
            response.put("schemaUploaded", schemaDefinition != null);
            return response;

        } catch (IOException error) {
            throw new IllegalStateException("Could not read uploaded dataset.", error);
        }
    }

    // --------------------------------------------------
    // AUTONOMOUS DATA QUALITY ASSESSMENT
    // --------------------------------------------------

    public PythonAgentClient.AgentAssessResponse assess(String sessionId) {
        validateSession(sessionId);
        AnalystSession session = sessionService.getSession(sessionId);

        session.markAnalyzing();
        sessionService.saveState(session);
        try {
            // If Python lost its in-memory session (e.g. restart/TTL), re-sync raw CSV from disk once
            PythonAgentClient.AgentAssessResponse response = executeWithSessionResync(
                    session,
                    () -> pythonAgentClient.assess(
                            session.getSessionId(),
                            session.getProfile(),
                            null,
                            session.getSchemaDefinition()
                    )
            );
            @SuppressWarnings("unchecked")
            Map<String, Object> assessmentMap = objectMapper.convertValue(response, Map.class);
            session.markCompleted(assessmentMap);
            sessionService.saveState(session);
            return response;
        } catch (SessionExpiredException error) {
            // Session was already removed during failed recovery; do not re-save it
            throw error;
        } catch (RuntimeException error) {
            session.markFailed(error.getMessage());
            sessionService.saveState(session);
            throw error;
        }
    }

    /**
     * Converts the typed AgentAssessResponse to a Map for EvaluationService compatibility.
     */
    @SuppressWarnings("unchecked")
    public Map<String, Object> assessAsMap(String sessionId) {
        PythonAgentClient.AgentAssessResponse response = assess(sessionId);
        return objectMapper.convertValue(response, Map.class);
    }

    // --------------------------------------------------
    // CHAT WITH AI AGENT
    // --------------------------------------------------

    public Map<String, Object> ask(String sessionId, String question) {
        validateSession(sessionId);
        if (question == null || question.isBlank()) {
            throw new IllegalArgumentException("Question cannot be empty.");
        }

        AnalystSession session = sessionService.getSession(sessionId);

        PythonAgentClient.AgentChatResponse chatResponse = executeWithSessionResync(
                session,
                () -> pythonAgentClient.askDetailed(
                        session.getSessionId(),
                        question,
                        session.getProfile(),
                        null,
                        session.getSchemaDefinition(),
                        session.getHistory()
                )
        );

        sessionService.recordChatTurn(session, question, chatResponse.answer());

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("sessionId", session.getSessionId());
        response.put("question", question);
        response.put("answer", chatResponse.answer());
        response.put("toolTrace", chatResponse.tool_trace() != null ? chatResponse.tool_trace() : List.of());
        response.put("elapsedSeconds", chatResponse.elapsed_seconds());
        response.put("history", session.getHistory());
        return response;
    }

    // --------------------------------------------------
    // DATASET PREVIEW (STREAMED FROM DISK FOR UI TABLE HIGHLIGHTING)
    // --------------------------------------------------

    public Map<String, Object> getDatasetPreview(String sessionId, int limit) {
        validateSession(sessionId);
        AnalystSession session = sessionService.getSession(sessionId);

        DatasetStorageService.PreviewResult preview =
                storageService.readPreview(session.getCsvPath(), limit);

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("sessionId", session.getSessionId());
        response.put("filename", session.getFilename());
        response.put("totalRows", session.getProfile().rowCount());
        response.put("returnedRows", preview.rows().size());
        response.put("columns", preview.columns());
        response.put("rows", preview.rows());
        return response;
    }

    // --------------------------------------------------
    // SESSION LIST & STATUS
    // --------------------------------------------------

    public List<Map<String, Object>> listSessions() {
        return sessionService.listSessions().stream()
                .map(session -> {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("sessionId", session.getSessionId());
                    item.put("filename", session.getFilename());
                    item.put("status", session.getStatus().name());
                    item.put("rowCount", session.getProfile() != null ? session.getProfile().rowCount() : 0);
                    item.put("columnCount", session.getProfile() != null ? session.getProfile().columnCount() : 0);
                    item.put("createdAt", session.getCreatedAt().toString());
                    item.put("lastAccessed", session.getLastAccessed().toString());
                    item.put("historySize", session.getHistory().size());
                    item.put("hasAssessment", session.getLastAssessment() != null);
                    return item;
                })
                .toList();
    }

    public Map<String, Object> getSessionStatus(String sessionId) {
        validateSession(sessionId);
        AnalystSession session = sessionService.getSession(sessionId);

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("sessionId", session.getSessionId());
        response.put("filename", session.getFilename());
        response.put("status", session.getStatus().name());
        response.put("createdAt", session.getCreatedAt().toString());
        response.put("lastAccessed", session.getLastAccessed().toString());
        response.put("historySize", session.getHistory().size());
        if (session.getLastError() != null) {
            response.put("lastError", session.getLastError());
        }
        return response;
    }

    // --------------------------------------------------
    // DELETE DATASET
    // --------------------------------------------------

    public Map<String, Object> deleteDataset(String sessionId) {
        validateSession(sessionId);
        sessionService.removeSession(sessionId);
        pythonAgentClient.deleteDatasetSafe(sessionId);

        return Map.of(
                "sessionId", sessionId,
                "message", "Dataset deleted successfully."
        );
    }

    // --------------------------------------------------
    // HELPERS
    // --------------------------------------------------

    /**
     * Runs a Python agent call and, if Python reports 404 (session expired or Python restarted),
     * re-uploads the raw CSV file from local disk once and retries the call.
     */
    private <T> T executeWithSessionResync(AnalystSession session, Supplier<T> action) {
        try {
            return action.get();
        } catch (PythonAgentException error) {
            if (!"PYTHON_SESSION_NOT_FOUND".equals(error.getErrorCode())) {
                throw error;
            }

            if (!storageService.exists(session.getCsvPath())) {
                sessionService.removeSession(session.getSessionId());
                throw new SessionExpiredException(
                        "Dataset file is no longer available for recovery. Please upload the dataset again.",
                        error
                );
            }

            log.warn(
                    "Python session {} not found (expired or restarted). Re-syncing raw CSV from disk...",
                    session.getSessionId()
            );

            pythonAgentClient.uploadDatasetFile(
                    session.getSessionId(),
                    session.getFilename(),
                    session.getCsvPath(),
                    session.getMetadata(),
                    session.getSchemaDefinition()
            );

            try {
                return action.get();
            } catch (PythonAgentException retryError) {
                if ("PYTHON_SESSION_NOT_FOUND".equals(retryError.getErrorCode())) {
                    sessionService.removeSession(session.getSessionId());
                    throw new SessionExpiredException(
                            "Session expired and could not be recovered. Please upload the dataset again.",
                            retryError
                    );
                }
                throw retryError;
            }
        }
    }

    private Map<String, Object> parseJsonObject(MultipartFile file, String label) {
        if (file == null || file.isEmpty()) {
            return null;
        }

        String filename = file.getOriginalFilename();
        if (filename == null || !filename.toLowerCase().endsWith(".json")) {
            throw new IllegalArgumentException(label + " file must be a JSON file.");
        }

        try {
            JsonNode root = objectMapper.readTree(file.getBytes());
            if (root == null || !root.isObject()) {
                throw new IllegalArgumentException(label + " must contain a valid JSON object.");
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> result = objectMapper.convertValue(root, Map.class);
            return result;
        } catch (IllegalArgumentException error) {
            throw error;
        } catch (Exception error) {
            throw new IllegalArgumentException(
                    "Could not parse " + label + " JSON: " + error.getMessage(),
                    error
            );
        }
    }

    private void validateSession(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            throw new IllegalArgumentException("Session ID is required.");
        }
    }
}
