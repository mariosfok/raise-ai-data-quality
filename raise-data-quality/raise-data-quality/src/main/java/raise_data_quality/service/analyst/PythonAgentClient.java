
package raise_data_quality.service.analyst;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import raise_data_quality.quality.CsvTable;
import raise_data_quality.service.CsvProfilerService;
import raise_data_quality.service.analyst.model.ChatMessage;

import java.util.List;

@Component
public class PythonAgentClient {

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
    // DATASET UPLOAD
    // --------------------------------------------------

    public void uploadDataset(
            String sessionId,
            String filename,
            CsvTable dataset
    ) {

        AgentDatasetRequest request = new AgentDatasetRequest(
                sessionId,
                filename,
                dataset.header(),
                dataset.rows()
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

        } catch (JacksonException error) {
            throw new IllegalStateException(
                    "Could not convert dataset to JSON.",
                    error
            );
        }
    }

    // --------------------------------------------------
    // DATASET DELETION
    // --------------------------------------------------

    public void deleteDataset(String sessionId) {

        System.out.println("Deleting dataset with sessionId: [" + sessionId + "]");

        restClient.delete()
                .uri("/datasets/{sessionId}", sessionId)
                .retrieve()
                .toBodilessEntity();
    }

    // --------------------------------------------------
    // CHAT
    // --------------------------------------------------

    public String ask(
            String sessionId,
            String question,
            CsvProfilerService.DatasetProfile profile,
            List<ChatMessage> history
    ){

        List<AgentMessage> messages = history.stream()
                .map(message -> new AgentMessage(
                        message.role(),
                        message.content()
                ))
                .toList();

        AgentChatRequest request = new AgentChatRequest(
                sessionId,
                question,
                profile,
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

            return response.answer();

        } catch (JacksonException error) {
            throw new IllegalStateException(
                    "Could not convert AI request to JSON.",
                    error
            );
        }
    }

    // --------------------------------------------------
    // REQUEST / RESPONSE MODELS
    // --------------------------------------------------

    private record AgentDatasetRequest(
            String session_id,
            String filename,
            List<String> columns,
            List<List<String>> rows
    ) {}

    private record AgentDatasetResponse(
            String message,
            String session_id,
            String filename,
            int row_count,
            int column_count
    ) {}

    private record AgentChatRequest(
            String session_id,
            String question,
            CsvProfilerService.DatasetProfile dataset_profile,
            List<AgentMessage> history
    ) {}

    private record AgentMessage(
            String role,
            String content
    ) {}

    private record AgentChatResponse(
            String answer
    ) {}
}
