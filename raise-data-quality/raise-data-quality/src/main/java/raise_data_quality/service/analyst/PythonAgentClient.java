package raise_data_quality.service.analyst;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.multipart.MultipartFile;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import raise_data_quality.quality.CsvTable;
import raise_data_quality.service.CsvProfilerService;
import raise_data_quality.service.analyst.model.ChatMessage;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

@Component
public class PythonAgentClient {

    private static final Logger log = LoggerFactory.getLogger(PythonAgentClient.class);

    private final RestClient restClient;
    private final ObjectMapper objectMapper;

    public PythonAgentClient(
            RestClient.Builder builder,
            ObjectMapper objectMapper,
            @Value("${agent.base-url:http://localhost:8001}") String baseUrl
    ) {
        this.restClient = builder
                .baseUrl(baseUrl)
                .build();
        this.objectMapper = objectMapper;
    }

    // --------------------------------------------------
    // DATASET + METADATA + SCHEMA UPLOAD (RAW CSV MULTIPART)
    // --------------------------------------------------

    /**
     * Streams a raw CSV file from local disk to Python via multipart/form-data
     * (POST /datasets/upload), avoiding JSON row-array serialization and double RAM usage.
     */
    public AgentDatasetResponse uploadDatasetFile(
            String sessionId,
            String filename,
            Path csvPath,
            Map<String, Object> metadata,
            Map<String, Object> schemaDefinition
    ) {
        MultiValueMap<String, Object> parts = new LinkedMultiValueMap<>();
        parts.add("session_id", sessionId);

        // Attach the raw CSV file from disk with its original filename and text/csv content type
        HttpHeaders fileHeaders = new HttpHeaders();
        fileHeaders.setContentType(MediaType.parseMediaType("text/csv"));
        String safeFilename = (filename != null && !filename.isBlank()) ? filename : "dataset.csv";
        fileHeaders.setContentDispositionFormData("file", safeFilename);
        parts.add("file", new HttpEntity<>(new FileSystemResource(csvPath), fileHeaders));

        if (metadata != null) {
            parts.add("metadata_json", serializeRequest(metadata, "metadata"));
        }
        if (schemaDefinition != null) {
            parts.add("schema_definition_json", serializeRequest(schemaDefinition, "schema"));
        }

        AgentDatasetResponse response = executeCall(
                () -> restClient.post()
                        .uri("/datasets/upload")
                        .contentType(MediaType.MULTIPART_FORM_DATA)
                        .body(parts)
                        .retrieve()
                        .body(AgentDatasetResponse.class),
                "dataset upload"
        );

        if (response == null || response.session_id() == null) {
            throw new PythonAgentException(
                    HttpStatus.BAD_GATEWAY,
                    "INVALID_AGENT_RESPONSE",
                    "Python AI Agent returned an empty dataset response.",
                    "python-agent",
                    true,
                    null
            );
        }
        return response;
    }

    // --------------------------------------------------
    // DATASET + METADATA + SCHEMA UPLOAD (LEGACY JSON)
    // --------------------------------------------------

    public AgentDatasetResponse uploadDataset(
            String sessionId,
            String filename,
            CsvTable dataset,
            Map<String, Object> metadata,
            Map<String, Object> schemaDefinition
    ) {
        AgentDatasetRequest request = new AgentDatasetRequest(
                sessionId,
                filename,
                dataset.header(),
                dataset.rows(),
                schemaDefinition,
                metadata
        );

        String jsonBody = serializeRequest(request, "dataset upload");

        // Send dataset payload to Python and translate any HTTP/network error cleanly
        AgentDatasetResponse response = executeCall(
                () -> restClient.post()
                        .uri("/datasets")
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(jsonBody)
                        .retrieve()
                        .body(AgentDatasetResponse.class),
                "dataset upload"
        );

        if (response == null || response.session_id() == null) {
            throw new PythonAgentException(
                    HttpStatus.BAD_GATEWAY,
                    "INVALID_AGENT_RESPONSE",
                    "Python AI Agent returned an empty dataset response.",
                    "python-agent",
                    true,
                    null
            );
        }
        return response;
    }

    public AgentDatasetResponse uploadDataset(
            String sessionId,
            MultipartFile datasetFile
    ) {
        try {
            String filename = datasetFile.getOriginalFilename();
            if (filename == null || filename.isBlank()) {
                filename = "dataset.csv";
            }
            String csvContent = new String(datasetFile.getBytes(), StandardCharsets.UTF_8);
            CsvTable csvTable = CsvTable.parse(csvContent);
            return uploadDataset(sessionId, filename, csvTable, null, null);
        } catch (IOException error) {
            throw new IllegalStateException(
                    "Could not read dataset file for Python AI Agent.",
                    error
            );
        }
    }

    // --------------------------------------------------
    // DATASET DELETION
    // --------------------------------------------------

    public void deleteDataset(String sessionId) {
        executeCall(
                () -> {
                    restClient.delete()
                            .uri("/datasets/{sessionId}", sessionId)
                            .retrieve()
                            .toBodilessEntity();
                    return null;
                },
                "dataset deletion"
        );
    }

    /**
     * Best-effort delete used when cleaning up expired sessions so background
     * cleanup never breaks if the Python service is temporarily unreachable.
     */
    public void deleteDatasetSafe(String sessionId) {
        try {
            deleteDataset(sessionId);
        } catch (RuntimeException error) {
            log.warn("Could not delete expired dataset {} from Python agent: {}", sessionId, error.getMessage());
        }
    }

    // --------------------------------------------------
    // AUTONOMOUS ASSESSMENT
    // --------------------------------------------------

    public AgentAssessResponse assess(
            String sessionId,
            CsvProfilerService.DatasetProfile profile,
            Map<String, Object> schemaDefinition
    ) {
        AgentAssessRequest request = new AgentAssessRequest(
                profile,
                schemaDefinition
        );

        String jsonBody = serializeRequest(request, "assessment");

        // Deserialize Python's /assess JSON directly into a typed DTO
        AgentAssessResponse response = executeCall(
                () -> restClient.post()
                        .uri("/assess/{sessionId}", sessionId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(jsonBody)
                        .retrieve()
                        .body(AgentAssessResponse.class),
                "assessment"
        );

        if (response == null || response.session_id() == null) {
            throw new PythonAgentException(
                    HttpStatus.BAD_GATEWAY,
                    "INVALID_AGENT_RESPONSE",
                    "Python AI Agent returned an empty assessment response.",
                    "python-agent",
                    true,
                    null
            );
        }
        return response;
    }

    // --------------------------------------------------
    // CHAT
    // --------------------------------------------------

    public AgentChatResponse askDetailed(
            String sessionId,
            String question,
            CsvProfilerService.DatasetProfile profile,
            Map<String, Object> schemaDefinition,
            List<ChatMessage> history
    ) {
        List<AgentMessage> messages = (history == null ? List.<ChatMessage>of() : history)
                .stream()
                .map(message -> new AgentMessage(message.role(), message.content()))
                .toList();

        AgentChatRequest request = new AgentChatRequest(
                sessionId,
                question,
                profile,
                schemaDefinition,
                messages
        );

        String jsonBody = serializeRequest(request, "chat");

        AgentChatResponse response = executeCall(
                () -> restClient.post()
                        .uri("/chat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(jsonBody)
                        .retrieve()
                        .body(AgentChatResponse.class),
                "chat"
        );

        if (response == null || response.answer() == null) {
            throw new PythonAgentException(
                    HttpStatus.BAD_GATEWAY,
                    "INVALID_AGENT_RESPONSE",
                    "Python AI Agent returned an empty chat response.",
                    "python-agent",
                    true,
                    null
            );
        }
        return response;
    }

    // --------------------------------------------------
    // SCHEMA SUGGESTION (SINGLE LLM GATEWAY)
    // --------------------------------------------------

    public JsonNode suggestSchema(
            String profileJson,
            String summaryJson,
            String datasetTitle,
            String datasetDescription
    ) {
        AgentSchemaSuggestRequest request = new AgentSchemaSuggestRequest(
                profileJson,
                summaryJson,
                datasetTitle,
                datasetDescription
        );

        String jsonBody = serializeRequest(request, "schema suggestion");

        JsonNode response = executeCall(
                () -> restClient.post()
                        .uri("/schema/suggest")
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(jsonBody)
                        .retrieve()
                        .body(JsonNode.class),
                "schema suggestion"
        );

        if (response == null || !response.path("fields").isArray()) {
            throw new PythonAgentException(
                    HttpStatus.BAD_GATEWAY,
                    "INVALID_AGENT_RESPONSE",
                    "Python AI Agent returned an invalid schema suggestion response.",
                    "python-agent",
                    true,
                    null
            );
        }
        return response;
    }

    // --------------------------------------------------
    // ERROR TRANSLATION & SERIALIZATION HELPERS
    // --------------------------------------------------

    private String serializeRequest(Object request, String operation) {
        try {
            return objectMapper.writeValueAsString(request);
        } catch (JacksonException error) {
            throw new IllegalStateException(
                    "Could not serialize " + operation + " request to JSON.",
                    error
            );
        }
    }

    /**
     * Executes an HTTP call against Python and translates low-level HTTP,
     * timeout, connection, or JSON errors into a typed PythonAgentException.
     */
    private <T> T executeCall(Supplier<T> call, String operation) {
        try {
            return call.get();
        } catch (RestClientResponseException error) {
            throw mapHttpError(error, operation);
        } catch (ResourceAccessException error) {
            // Distinguish read/connect timeouts from "service unreachable"
            if (isTimeout(error)) {
                throw new PythonAgentException(
                        HttpStatus.GATEWAY_TIMEOUT,
                        "AI_AGENT_TIMEOUT",
                        "Python AI Agent timed out during " + operation + ".",
                        "python-agent",
                        true,
                        error
                );
            }
            throw new PythonAgentException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "AI_AGENT_UNAVAILABLE",
                    "Python AI Agent is unreachable during " + operation + ".",
                    "python-agent",
                    true,
                    error
            );
        } catch (RestClientException error) {
            // Covers invalid / unparseable JSON responses from Python
            throw new PythonAgentException(
                    HttpStatus.BAD_GATEWAY,
                    "INVALID_AGENT_RESPONSE",
                    "Invalid response from Python AI Agent during " + operation + ".",
                    "python-agent",
                    true,
                    error
            );
        }
    }

    private PythonAgentException mapHttpError(RestClientResponseException error, String operation) {
        int statusCode = error.getStatusCode().value();
        String detail = extractPythonDetail(error.getResponseBodyAsString());

        return switch (statusCode) {
            case 400 -> new PythonAgentException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_REQUEST",
                    detail != null ? detail : "Python AI Agent rejected the " + operation + " request.",
                    "python-agent",
                    false,
                    error
            );
            case 404 -> new PythonAgentException(
                    HttpStatus.NOT_FOUND,
                    "PYTHON_SESSION_NOT_FOUND",
                    detail != null ? detail : "Dataset session was not found in Python AI Agent.",
                    "python-agent",
                    false,
                    error
            );
            case 409 -> new PythonAgentException(
                    HttpStatus.CONFLICT,
                    "SESSION_CONFLICT",
                    detail != null ? detail : "Dataset session already exists in Python AI Agent.",
                    "python-agent",
                    false,
                    error
            );
            // Translate Python's 413 upload-size rejection into a non-retryable PAYLOAD_TOO_LARGE error
            case 413 -> new PythonAgentException(
                    HttpStatus.valueOf(413),
                    "PAYLOAD_TOO_LARGE",
                    detail != null ? detail : "Uploaded dataset exceeds the maximum allowed size.",
                    "python-agent",
                    false,
                    error
            );
            // Forward free-tier/provider rate limits as 429 retryable instead of a generic 502
            case 429 -> new PythonAgentException(
                    HttpStatus.TOO_MANY_REQUESTS,
                    "LLM_RATE_LIMITED",
                    detail != null ? detail : "LLM rate limit reached during " + operation + ". Please wait and retry.",
                    "python-agent",
                    true,
                    error
            );
            case 502 -> new PythonAgentException(
                    HttpStatus.BAD_GATEWAY,
                    "LLM_UNAVAILABLE",
                    detail != null ? detail : "LLM communication error during " + operation + ".",
                    "python-agent",
                    true,
                    error
            );
            case 504 -> new PythonAgentException(
                    HttpStatus.GATEWAY_TIMEOUT,
                    "AI_AGENT_TIMEOUT",
                    detail != null ? detail : "Python AI Agent timed out during " + operation + ".",
                    "python-agent",
                    true,
                    error
            );
            default -> new PythonAgentException(
                    HttpStatus.BAD_GATEWAY,
                    "AI_AGENT_ERROR",
                    detail != null ? detail : "Python AI Agent failed during " + operation + " (HTTP " + statusCode + ").",
                    "python-agent",
                    statusCode >= 500,
                    error
            );
        };
    }

    private String extractPythonDetail(String body) {
        if (body == null || body.isBlank()) {
            return null;
        }
        try {
            JsonNode root = objectMapper.readTree(body);
            JsonNode detailNode = root.path("detail");
            if (detailNode.isString() && !detailNode.asText().isBlank()) {
                return detailNode.asText();
            }
        } catch (JacksonException ignored) {
            // Response body was not JSON; fall back to default message
        }
        return null;
    }

    private boolean isTimeout(Throwable throwable) {
        Throwable current = throwable;
        while (current != null) {
            if (current instanceof HttpTimeoutException || current instanceof SocketTimeoutException) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    // --------------------------------------------------
    // REQUEST / RESPONSE DTO MODELS
    // --------------------------------------------------

    public record AgentDatasetResponse(
            String message,
            String session_id,
            String filename,
            int row_count,
            int column_count,
            Boolean metadata_present,
            Boolean schema_present
    ) {}

    public record AgentToolTraceItem(
            int step,
            String tool,
            Map<String, Object> arguments,
            String status,
            int duration_ms
    ) {}

    public record AgentFinding(
            String id,
            String dimension,
            String column,
            String issue,
            String severity,
            List<Integer> rows,
            List<String> evidence,
            String explanation,
            String recommendation,
            String source_tool,
            String origin,
            String verification,
            Integer ignored_invalid_rows
    ) {}

    public record AgentAssessResponse(
            String session_id,
            String filename,
            int row_count,
            String summary,
            List<AgentFinding> findings,
            List<Map<String, Object>> rejected_findings,
            Map<String, Integer> findings_per_dimension,
            Map<String, Integer> verification_counts,
            List<AgentToolTraceItem> tool_trace,
            Double elapsed_seconds,
            String parse_error
    ) {}

    private record AgentDatasetRequest(
            String session_id,
            String filename,
            List<String> columns,
            List<List<String>> rows,
            Map<String, Object> schema_definition,
            Map<String, Object> metadata
    ) {}

    private record AgentAssessRequest(
            CsvProfilerService.DatasetProfile dataset_profile,
            Map<String, Object> schema_definition
    ) {}

    private record AgentChatRequest(
            String session_id,
            String question,
            CsvProfilerService.DatasetProfile dataset_profile,
            Map<String, Object> schema_definition,
            List<AgentMessage> history
    ) {}

    private record AgentMessage(
            String role,
            String content
    ) {}

    private record AgentSchemaSuggestRequest(
            String profile_json,
            String summary_json,
            String dataset_title,
            String dataset_description
    ) {}

    public record AgentChatResponse(
            String session_id,
            String answer,
            List<AgentToolTraceItem> tool_trace,
            Double elapsed_seconds,
            Boolean metadata_used,
            Boolean schema_used
    ) {}
}
