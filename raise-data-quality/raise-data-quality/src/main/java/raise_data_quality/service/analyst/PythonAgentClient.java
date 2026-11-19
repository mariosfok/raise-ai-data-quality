
package raise_data_quality.service.analyst;

import org.springframework.beans.factory.annotation.Value;
import java.nio.charset.StandardCharsets;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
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

    public String ask(
            String question,
            CsvProfilerService.DatasetProfile profile,
            List<ChatMessage> history
    ) {

        List<AgentMessage> messages = history.stream()
                .map(message -> new AgentMessage(
                        message.role(),
                        message.content()
                ))
                .toList();

        AgentChatRequest request = new AgentChatRequest(
                question,
                profile,
                messages
        );

        try {
            // Convert the Java object into JSON explicitly.
            String jsonBody = objectMapper.writeValueAsString(request);
            
            // Send the JSON to the Python FastAPI service.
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

    private record AgentChatRequest(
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
