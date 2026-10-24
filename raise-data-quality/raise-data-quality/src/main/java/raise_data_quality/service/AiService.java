package raise_data_quality.service;

import tools.jackson.databind.JsonNode;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.Map;

@Service
public class AiService {

    // Initialize the HTTP client for the local LM Studio server
    private final RestClient restClient = RestClient.builder()
            .baseUrl("http://localhost:1234")
            .build();







    /**
     * Matches the columns found in the CSV to the expected fields in the maDMP payload schema.
     */
    public String matchColumns(String csvColumns, String payloadSchema) {
        String prompt = """
            Match the CSV column names to the fields in the maDMP payload schema.

            CSV columns:
            %s

            maDMP payload schema:
            %s

            Rules:
            - Match fields based on their meaning, not only exact spelling.
            - For example, SepalLengthCm may match sepal_length.
            - Species may match variety if their meanings are compatible.
            - Do not invent fields that are not in the schema.
            - If a column has no suitable match, mark it as unmatched.
            - Return the result as JSON.
            """.formatted(csvColumns, payloadSchema);

        //Build the request payload
        //Define the schema for a single column match
        Map<String, Object> matchSchema = Map.of(
                "type", "object",
                "properties", Map.of(
                        "csvColumn", Map.of("type", "string"),
                        "schemaField", Map.of(
                                "type", List.of("string", "null")
                        ),
                        "matched", Map.of("type", "boolean")
                ),
                "required", List.of("csvColumn", "schemaField", "matched"),
                "additionalProperties", false
        );

         //Define the schema for the entire matching response
        Map<String, Object> matchesResponseSchema = Map.of(
                "type", "object",
                "properties", Map.of(
                        "matches", Map.of(
                                "type", "array",
                                "items", matchSchema
                        )
                ),
                "required", List.of("matches"),
                "additionalProperties", false
        );

       //Wrap the response schema in OpenAI's strict Structured Output format
        Map<String, Object> jsonSchema = Map.of(
                "name", "column_matching",
                "strict", true,
                "schema", matchesResponseSchema
        );

       //Build the request payload
        Map<String, Object> request = Map.of(
                "model", "qwen2.5-7b-instruct-1m",
                "messages", List.of(
                        Map.of(
                                "role", "user",
                                "content", prompt
                        )
                ),
                "response_format", Map.of(
                        "type", "json_schema",
                        "json_schema", jsonSchema
                ),

                "chat_template_kwargs", Map.of("enable_thinking", false),
                "temperature", 0.1,
                "max_tokens", 1000,
                "stream", false
        );

        //Execute the POST request to the local LLM server
        JsonNode response = restClient.post()
                .uri("/v1/chat/completions")
                .body(request)
                .retrieve()
                .body(JsonNode.class);

        String finishReason = response.path("choices").path(0).path("finish_reason").asText("");
        if ("length".equals(finishReason)) {
            throw new IllegalStateException(
                    "AI response was truncated (hit max_tokens). Increase max_tokens and retry."
            );
        }
        if (response == null) {
            throw new IllegalStateException(
                    "The AI returned an empty response"
            );
        }

        //Extract the generated JSON string from the response payload
        return response.path("choices")
                .path(0)
                .path("message")
                .path("content")
                .asText();
    }

}
