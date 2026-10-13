
package raise_data_quality.service;

import tools.jackson.databind.JsonNode;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.Map;

@Service
public class AiService {

    private final RestClient restClient = RestClient.builder()
            .baseUrl("http://localhost:1234")
            .build();

    public String analyzeCsv(String csvContent) {

        Map<String, Object> request = Map.of(
                "model", "qwen/qwen3-vl-8b",
                "messages", List.of(
                        Map.of(
                                "role", "system",
                                "content", """
                                        You are a data quality assistant.
                                        Identify missing values and invalid data types.
                                        Explain each issue and its location.
                                        Do not invent corrected values.
                                        """
                        ),
                        Map.of(
                                "role", "user",
                                "content", "Analyze this CSV:\n" + csvContent
                        )
                ),
                "temperature", 0.2,
                "max_tokens", 500,
                "stream", false
        );

        JsonNode response = restClient.post()
                .uri("/v1/chat/completions")
                .body(request)
                .retrieve()
                .body(JsonNode.class);

        if (response == null) {
            throw new IllegalStateException(
                    "The AI returned an empty response"
            );
        }

        return response.path("choices")
                .path(0)
                .path("message")
                .path("content")
                .asText();
    }
}
