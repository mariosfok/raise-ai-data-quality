package raise_data_quality.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import raise_data_quality.quality.CsvTable;
import raise_data_quality.service.analyst.AnalystSessionService;
import raise_data_quality.service.analyst.PythonAgentClient;
import raise_data_quality.service.analyst.model.AnalystSession;
import raise_data_quality.service.analyst.model.ChatMessage;
import raise_data_quality.service.validation.DataQualityChecker;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class AiAgentService {

    private static final Logger log = LoggerFactory.getLogger(AiAgentService.class);

    private final PythonAgentClient pythonAgentClient;
    private final AnalystSessionService sessionService;
    private final DataQualityChecker dataQualityChecker;
    private final ObjectMapper objectMapper;

    public AiAgentService(
            PythonAgentClient pythonAgentClient,
            AnalystSessionService sessionService,
            DataQualityChecker dataQualityChecker,
            ObjectMapper objectMapper
    ) {
        this.pythonAgentClient = pythonAgentClient;
        this.sessionService = sessionService;
        this.dataQualityChecker = dataQualityChecker;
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

        try {
            byte[] csvBytes = file.getBytes();
            String csvContent = new String(csvBytes, StandardCharsets.UTF_8);
            CsvTable csvTable = CsvTable.parse(csvContent);

            if (csvTable.header() == null || csvTable.header().isEmpty()) {
                throw new IllegalArgumentException("CSV must contain column headers.");
            }

            Map<String, Object> metadata = parseJsonObject(metadataFile, "Metadata");
            Map<String, Object> schemaDefinition = parseJsonObject(madmpFile, "Schema/maDMP");

            // Run Java rule-based quality checks so the Python agent receives
            // deterministic findings as initial hints.
            Map<String, Object> javaFindings = runDeterministicChecks(csvBytes, schemaDefinition);

            AnalystSession session = sessionService.createSession(
                    filename,
                    csvTable,
                    metadata,
                    schemaDefinition,
                    javaFindings
            );

            try {
                pythonAgentClient.uploadDataset(
                        session.getSessionId(),
                        filename,
                        csvTable,
                        metadata,
                        schemaDefinition
                );
            } catch (RuntimeException error) {
                sessionService.removeSession(session.getSessionId());
                throw error;
            }

            Map<String, Object> response = new LinkedHashMap<>();
            response.put("message", "Dataset uploaded successfully.");
            response.put("sessionId", session.getSessionId());
            response.put("filename", filename);
            response.put("rowCount", csvTable.rows().size());
            response.put("columnCount", csvTable.header().size());
            response.put("metadataUploaded", metadata != null);
            response.put("schemaUploaded", schemaDefinition != null);
            response.put("javaFindingsCount", javaFindings != null ? javaFindings.get("totalFindings") : 0);
            return response;

        } catch (IOException error) {
            throw new IllegalStateException("Could not read uploaded dataset.", error);
        }
    }

    // --------------------------------------------------
    // AUTONOMOUS DATA QUALITY ASSESSMENT
    // --------------------------------------------------

    public Map<String, Object> assess(String sessionId, boolean includeJavaHints) {
        validateSession(sessionId);
        AnalystSession session = sessionService.getSession(sessionId);

        return pythonAgentClient.assess(
                session.getSessionId(),
                session.getProfile(),
                includeJavaHints ? session.getDataQualityFindings() : null,
                session.getSchemaDefinition()
        );
    }

    public void streamAssess(
            String sessionId,
            boolean includeJavaHints,
            SseEmitter emitter
    ) throws IOException {
        validateSession(sessionId);
        AnalystSession session = sessionService.getSession(sessionId);

        pythonAgentClient.streamAssess(
                session.getSessionId(),
                session.getProfile(),
                includeJavaHints ? session.getDataQualityFindings() : null,
                session.getSchemaDefinition(),
                emitter
        );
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

        // Send the question along with session context and previous chat history to Python
        PythonAgentClient.AgentChatResponse chatResponse = pythonAgentClient.askDetailed(
                session.getSessionId(),
                question,
                session.getProfile(),
                session.getDataQualityFindings(),
                session.getSchemaDefinition(),
                session.getHistory()
        );

        // Save both the user's question and the agent's answer only after Python succeeds
        session.addMessage(new ChatMessage("user", question));
        session.addMessage(new ChatMessage("assistant", chatResponse.answer()));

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
    // DATASET PREVIEW (FOR UI TABLE HIGHLIGHTING)
    // --------------------------------------------------

    public Map<String, Object> getDatasetPreview(String sessionId, int limit) {
        validateSession(sessionId);
        AnalystSession session = sessionService.getSession(sessionId);
        CsvTable table = session.getDataset();

        int safeLimit = Math.max(1, Math.min(limit, 500));
        List<List<String>> allRows = table.rows();
        int count = Math.min(allRows.size(), safeLimit);

        List<Map<String, Object>> previewRows = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            Map<String, Object> rowItem = new LinkedHashMap<>();
            rowItem.put("rowNumber", i + 1); // 1-based to match Python agent findings
            rowItem.put("values", allRows.get(i));
            previewRows.add(rowItem);
        }

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("sessionId", session.getSessionId());
        response.put("filename", session.getFilename());
        response.put("totalRows", allRows.size());
        response.put("returnedRows", previewRows.size());
        response.put("columns", table.header());
        response.put("rows", previewRows);
        return response;
    }

    // --------------------------------------------------
    // DELETE DATASET
    // --------------------------------------------------

    public Map<String, Object> deleteDataset(String sessionId) {
        validateSession(sessionId);
        sessionService.removeSession(sessionId);
        pythonAgentClient.deleteDataset(sessionId);

        return Map.of(
                "sessionId", sessionId,
                "message", "Dataset deleted successfully."
        );
    }

    // --------------------------------------------------
    // HELPERS
    // --------------------------------------------------

    private Map<String, Object> runDeterministicChecks(
            byte[] csvBytes,
            Map<String, Object> schemaDefinition
    ) {
        try {
            JsonNode schemaNode = schemaDefinition != null
                    ? objectMapper.valueToTree(schemaDefinition)
                    : objectMapper.createObjectNode().put("type", "object");

            DataQualityChecker.ValidationResult result = dataQualityChecker.validate(
                    () -> new ByteArrayInputStream(csvBytes),
                    schemaNode,
                    Map.of()
            );

            List<Map<String, Object>> compactFindings = new ArrayList<>();
            int limit = Math.min(result.findings().size(), 80);
            for (int i = 0; i < limit; i++) {
                DataQualityChecker.Finding f = result.findings().get(i);
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("dimension", f.dimension());
                item.put("column", f.column());
                item.put("issue", f.issue());
                item.put("batch", f.batch());
                item.put("value", f.value());
                item.put("severity", f.severity());
                item.put("explanation", f.explanation());
                compactFindings.add(item);
            }

            Map<String, Object> summary = new LinkedHashMap<>();
            summary.put("totalFindings", result.findings().size());
            summary.put("truncated", result.findings().size() > limit);
            summary.put("findings", compactFindings);
            return summary;
        } catch (Exception error) {
            log.warn("Deterministic pre-check skipped due to error: {}", error.getMessage());
            return null;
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
