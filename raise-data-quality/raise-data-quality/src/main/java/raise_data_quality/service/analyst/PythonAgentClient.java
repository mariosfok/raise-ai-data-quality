package raise_data_quality.service.analyst;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.multipart.MultipartFile;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import raise_data_quality.quality.CsvTable;
import raise_data_quality.service.CsvProfilerService;
import raise_data_quality.service.analyst.model.ChatMessage;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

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
    // DATASET + METADATA + SCHEMA UPLOAD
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

        try {
            String jsonBody = objectMapper.writeValueAsString(request);

            AgentDatasetResponse response = restClient.post()
                    .uri("/datasets")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(jsonBody)
                    .retrieve()
                    .body(AgentDatasetResponse.class);

            if (response == null || response.session_id() == null) {
                throw new IllegalStateException(
                        "Python AI Agent returned an empty dataset response."
                );
            }
            return response;

        } catch (JacksonException error) {
            throw new IllegalStateException(
                    "Could not convert dataset and metadata to JSON.",
                    error
            );
        }
    }

    public AgentDatasetResponse uploadDataset(
            String sessionId,
            String filename,
            CsvTable dataset,
            Map<String, Object> metadata
    ) {
        return uploadDataset(sessionId, filename, dataset, metadata, null);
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
        restClient.delete()
                .uri("/datasets/{sessionId}", sessionId)
                .retrieve()
                .toBodilessEntity();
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

    public Map<String, Object> assess(
            String sessionId,
            CsvProfilerService.DatasetProfile profile,
            Map<String, Object> dataQualityFindings,
            Map<String, Object> schemaDefinition
    ) {
        AgentAssessRequest request = new AgentAssessRequest(
                profile,
                dataQualityFindings,
                schemaDefinition
        );

        try {
            String jsonBody = objectMapper.writeValueAsString(request);

            Map<String, Object> response = restClient.post()
                    .uri("/assess/{sessionId}", sessionId)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(jsonBody)
                    .retrieve()
                    .body(new ParameterizedTypeReference<>() {});

            if (response == null) {
                throw new IllegalStateException("Python AI Agent returned an empty assessment response.");
            }
            return response;

        } catch (JacksonException error) {
            throw new IllegalStateException(
                    "Could not convert assessment request to JSON.",
                    error
            );
        }
    }

    // --------------------------------------------------
    // CHAT
    // --------------------------------------------------

    public AgentChatResponse askDetailed(
            String sessionId,
            String question,
            CsvProfilerService.DatasetProfile profile,
            Map<String, Object> dataQualityFindings,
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
                dataQualityFindings,
                schemaDefinition,
                messages
        );

        try {
            String jsonBody = objectMapper.writeValueAsString(request);

            AgentChatResponse response = restClient.post()
                    .uri("/chat")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(jsonBody)
                    .retrieve()
                    .body(AgentChatResponse.class);

            if (response == null || response.answer() == null) {
                throw new IllegalStateException(
                        "Python AI Agent returned an empty response."
                );
            }
            return response;

        } catch (JacksonException error) {
            throw new IllegalStateException(
                    "Could not convert AI request to JSON.",
                    error
            );
        }
    }

    public String ask(
            String sessionId,
            String question,
            CsvProfilerService.DatasetProfile profile,
            List<ChatMessage> history
    ) {
        return askDetailed(sessionId, question, profile, null, null, history).answer();
    }

    // --------------------------------------------------
    // REQUEST / RESPONSE MODELS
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
            Map<String, Object> data_quality_findings,
            Map<String, Object> schema_definition
    ) {}

    private record AgentChatRequest(
            String session_id,
            String question,
            CsvProfilerService.DatasetProfile dataset_profile,
            Map<String, Object> data_quality_findings,
            Map<String, Object> schema_definition,
            List<AgentMessage> history
    ) {}

    private record AgentMessage(
            String role,
            String content
    ) {}

    public record AgentChatResponse(
            String session_id,
            String answer,
            List<Map<String, Object>> tool_trace,
            Double elapsed_seconds,
            Boolean metadata_used,
            Boolean schema_used
    ) {}
}
