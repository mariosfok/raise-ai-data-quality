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
     * Analyzes the given CSV content based on the provided maDMP schema to find data quality issues.
     */
    public String analyzeCsv(String csvContent, String schemaContent) {

        //Define the schema for a single data quality finding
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

                        "row", Map.of(
                                "type", "integer",
                                "description", "1-based data row number, excluding the CSV header."
                        ),
                        "column", Map.of(
                                "type", "string",
                                "description", "Exact column name from the CSV header."
                        ),
                        "value", Map.of(
                                "type", List.of("string", "null"),
                                "description", "Actual cell value as it appears in the CSV, or null if missing."
                        ),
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

        //Define the schema for the entire AI response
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

        //Wrap the response schema in OpenAI's strict Structured Output format
        Map<String, Object> jsonSchema = Map.of(
                "name", "data_quality_analysis",
                "strict", true,
                "schema", responseSchema
        );



        //Build the payload containing the prompt and the instructions
        Map<String, Object> request = Map.of(
                "model", "qwen2.5-7b-instruct-1m",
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
                                        - Each distinct problem must appear exactly once in findings.
                                        - Before adding a finding, check whether the same row, column, value, and dimension already exists. If it does, do not add it again.
                                        - Never classify a missing or empty value as validity. Use completeness instead.
                                        - Never classify a duplicate record as consistency. Use uniqueness instead.
                                        - Do not invent findings when there is insufficient evidence. Read the CSV strictly.
                                        - Always choose the most specific dimension supported by the data.
                                        - In the value field, return the actual value as it appears in the CSV. For a missing value, return the JSON value null, not the string "null".
                                        - Preserve the existing JSON schema and all required response fields.
                                        - If a value is empty, blank, or missing, classify it only as completeness, never as validity.
                                        - Check validity only for non-empty values that violate the expected schema type or constraints.
                                        - Report each distinct data quality problem only once; do not report the same problem under multiple dimensions.
                                        
                                        CRITICAL INSTRUCTIONS FOR CSV PARSING:
                                        - For the 'row' field, you MUST use the physical line number of the CSV data, starting from 1 for the first data row (right after the header). DO NOT use the value of the 'Id' column.
                                        - Do NOT invent or hallucinate missing values. Only report a completeness issue if the cell is genuinely empty or NaN in the provided CSV text.
                                        """
                        ),
                        Map.of(
                                "role", "user",
                                "content", """
    Analyze the following CSV using the provided maDMP schema.

    CSV:
    %s

    maDMP schema:
    %s
    """.formatted(csvContent, schemaContent)
                        )
                ),
                "response_format", Map.of(
                        "type", "json_schema",
                        "json_schema", jsonSchema
                ),
                "chat_template_kwargs", Map.of("enable_thinking", false),
                "temperature", 0.0,// Set to 0.0 to make the model deterministic and avoid hallucinations
                "max_tokens", 8000,
                "stream", false
        );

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
        String content = response.path("choices")
                .path(0)
                .path("message")
                .path("content")
                .asText();

        // Log the response when the model returns empty content.
        if (content.isBlank()) {
            System.out.println("AI response: " + response.toPrettyString());

            throw new IllegalStateException(
                    "The AI returned empty analysis content"
            );
        }


        return content;
    }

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
                "max_tokens", 8000,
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
