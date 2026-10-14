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

        Map<String, Object> findingSchema = Map.of(
                "type", "object",
                "properties", Map.of(
                        "dimension", Map.of(
                                "type", "string",
                                "enum", List.of(
                                        "completeness",
                                        "validity",
                                        "uniqueness",
                                        "consistency",
                                        "timeliness",
                                        "other"
                                )
                        ),
                        "issue", Map.of("type", "string"),
                        "row", Map.of("type", "integer"),
                        "column", Map.of("type", "string"),
                        "value", Map.of("type", "string"),
                        "explanation", Map.of("type", "string"),
                        "severity", Map.of(
                                "type", "string",
                                "enum", List.of(
                                        "low", "medium", "high"
                                )
                        )
                ),
                "required", List.of(
                        "dimension",
                        "issue",
                        "row",
                        "column",
                        "value",
                        "explanation",
                        "severity"
                ),
                "additionalProperties", false
        );

        Map<String, Object> responseSchema = Map.of(
                "type", "object",
                "properties", Map.of(
                        "summary", Map.of("type", "string"),
                        "findings", Map.of(
                                "type", "array",
                                "items", findingSchema
                        )
                ),
                "required", List.of("summary", "findings"),
                "additionalProperties", false
        );

        Map<String, Object> jsonSchema = Map.of(
                "name", "data_quality_analysis",
                "strict", true,
                "schema", responseSchema
        );

        Map<String, Object> request = Map.of(
                "model", "qwen/qwen3-vl-8b",
                "messages", List.of(
                        Map.of(
                                "role", "system",
                                "content", """
                                        Data quality classification rules:
                                        
                                        1. completeness: Use this dimension when a value is missing, null, empty, or contains only whitespace.
                                        
                                        2. validity: Use this dimension when a value exists but does not comply with the expected data type or a clearly defined validation rule. For example, "abc" in an age column that is expected to contain numeric values.
                                        
                                        3. uniqueness: Use this dimension when duplicate records or values that violate a uniqueness rule are found.
                                        
                                        4. consistency: Use this dimension when conflicting values or contradictions exist between related fields or records.
                                        
                                        5. timeliness: Use this dimension when there is sufficient evidence that data is outdated or does not meet the required update frequency.
                                        
                                        Additional rules:
                                        - Never classify a missing or empty value as validity. Use completeness instead.
                                        - Never classify a duplicate record as consistency. Use uniqueness instead.
                                        - Do not invent findings when there is insufficient evidence.
                                        - Always choose the most specific dimension supported by the data.
                                        - In the value field, return the actual value as it appears in the CSV. For a missing value, return the JSON value null, not the string "null".
                                        - Preserve the existing JSON schema and all required response fields.
                                        
                                        """
                        ),
                        Map.of(
                                "role", "user",
                                "content", "Analyze this CSV:\n" + csvContent
                        )
                ),
                "response_format", Map.of(
                        "type", "json_schema",
                        "json_schema", jsonSchema
                ),
                "temperature", 0.2,
                "max_tokens", 1500,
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

        String content = response.path("choices")
                .path(0)
                .path("message")
                .path("content")
                .asText();

        if (content.isBlank()) {
            throw new IllegalStateException(
                    "The AI returned empty analysis content"
            );
        }

        return content;
    }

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

        Map<String, Object> request = Map.of(
                "model", "qwen/qwen3-vl-8b",
                "messages", List.of(
                        Map.of(
                                "role", "user",
                                "content", prompt
                        )
                ),
                "temperature", 0.1,
                "max_tokens", 1000,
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
