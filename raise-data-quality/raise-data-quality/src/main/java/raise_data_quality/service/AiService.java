package raise_data_quality.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.Map;

@Service
public class AiService {

    private static final Map<String, Object> STRING = Map.of("type", "string");
    private static final Map<String, Object> NUMBER = Map.of("type", "number");

    private final RestClient restClient;
    private final String model;

    public AiService(@Value("${ai.base-url}") String baseUrl,
                     @Value("${ai.model}") String model) {
        this.model = model;
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(Duration.ofSeconds(120));
        this.restClient = RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(factory)
                .build();
    }

    public String describeColumns(String summaryJson, String schemaJson) {
        String prompt = """
                You are a schema-matching assistant. Match each CSV column to the most appropriate field
                in the maDMP payload schema using column names, statistical profiles, sample values, and field descriptions.

                CSV Columns:
                %s

                maDMP Payload Schema:
                %s

                Rules:
                - Match semantically equivalent names even if formatting or units differ
                  (e.g., "SepalLengthCm" matches "sepal_length", "user_id" matches "id").
                - Verify that the column's data type and sample values are compatible with the schema field.
                - If no schema field corresponds to a column, set schemaField to null.
                - Use exact CSV column names and exact schema property names. Do not invent names.
                - Set confidence between 0.0 and 1.0 (use >= 0.8 when clearly the same concept).
                """.formatted(summaryJson, schemaJson);

        Map<String, Object> column = object(Map.of(
                "column", STRING,
                "schemaField", Map.of("type", List.of("string", "null")),
                "role", Map.of("type", "string",
                        "enum", List.of("identifier", "measurement", "category", "date", "text")),
                "confidence", NUMBER));

        return ask(prompt, "columns", object(Map.of("columns", array(column))), 1500);
    }

    public String assessDataQuality(String profileJson, String metadataJson, String schemaJson) {
        String prompt = """
                You are a Data Quality Auditor. Analyze the dataset using its column profile,
                dataset metadata, and maDMP payload schema.
                Report genuine data quality defects across completeness, validity, uniqueness,
                consistency, and plausibility.

                COLUMN PROFILE:
                %s

                DATASET & maDMP METADATA:
                %s

                maDMP PAYLOAD SCHEMA:
                %s

                Set 'recommendation' to a concrete actionable fix sentence, never a category name.
                
                AUDIT RULES: 
                1. PLAUSIBILITY & OUTLIERS: Always compare each numeric column's `min`, `max`, `mean`, and rare `topValues`
                   against the expected ranges in the metadata and real-world domain scale (e.g., a 54 cm or 150 cm
                   flower petal/sepal when metadata states 0.1–7.9 cm is a clear unit error or extreme outlier).
                   ALWAYS set `dimension` to "plausibility" for physically unrealistic values or unit scale errors,
                   and give `issue` a descriptive title (e.g., "Implausible value / unit scale error"), NOT the dimension name.
                2. CONSISTENCY: Report variant spellings, casing differences, or inconsistent separators in categorical values
                   (e.g., "Iris-setosa" vs "iris-setosa").
                3. COMPLETENESS & UNIQUENESS: Report unexpected missingness or duplicate identifiers.
                4. NOISE FILTER: Do NOT report historical literature citations in metadata as data errors, and do NOT flag
                   normal values that fall cleanly within expected ranges.
                5. EVIDENCE: Output ONLY exact raw cell values from `topValues` or `min`/`max` (e.g., "54.0", "0.01").
                   NEVER append counts like "54.0:1".
                6. NEGATIVE RULE (CRITICAL): NEVER output a finding to say that a column is valid, complete, unique, or clean.
                   If a dimension has no actual defect, OMIT it completely. Only output genuine errors/anomalies.
                """.formatted(profileJson, metadataJson, schemaJson);

        Map<String, Object> finding = object(Map.of(
                "dimension", Map.of(
                        "type", "string",
                        "enum", List.of("completeness", "validity", "uniqueness", "consistency", "plausibility")
                ),
                "column", Map.of("type", List.of("string", "null")),
                "issue", STRING,
                "severity", Map.of("type", "string", "enum", List.of("low", "medium", "high")),
                "explanation", STRING,
                "evidence", array(STRING),
                "recommendation", STRING
        ));

        return ask(prompt, "data_quality_assessment", object(Map.of("findings", array(finding))), 1800);
    }

    public String analyzeMetadata(
            String profileJson,
            String datasetTitle,
            String datasetDescription,
            String existingSchemaJson
    ) {
        String prompt = """
                Analyze the dataset profile and metadata.
                Dataset title: %s
                Dataset description: %s
                CSV profile: %s
                Existing maDMP payload schema: %s
                """.formatted(
                datasetTitle == null || datasetTitle.isBlank() ? "Not provided" : datasetTitle,
                datasetDescription == null || datasetDescription.isBlank() ? "Not provided" : datasetDescription,
                profileJson,
                existingSchemaJson == null || existingSchemaJson.isBlank() ? "Not provided" : existingSchemaJson
        );

        Map<String, Object> column = object(Map.of(
                "column", STRING,
                "inferredMeaning", STRING,
                "inferredDataType", Map.of("type", "string",
                        "enum", List.of("string", "integer", "number", "date", "boolean", "unknown")),
                "semanticType", Map.of("type", "string",
                        "enum", List.of("identifier", "measurement", "category", "date", "text", "unknown")),
                "confidence", NUMBER,
                "evidence", STRING
        ));

        Map<String, Object> responseSchema = object(Map.of(
                "datasetSummary", STRING,
                "columns", array(column),
                "metadataObservations", array(STRING),
                "uncertainties", array(STRING)
        ));

        return ask(prompt, "metadata_analysis", responseSchema, 2500);
    }

    public String suggestSchema(
            String profileJson,
            String summaryJson,
            String datasetTitle,
            String datasetDescription
    ) {
        String prompt = """
                Propose a JSON Schema (maDMP payload_schema) for this CSV dataset.
                Dataset title: %s
                Dataset description: %s
                Column profile: %s
                Most frequent values: %s
                """.formatted(
                datasetTitle == null || datasetTitle.isBlank() ? "Not provided" : datasetTitle,
                datasetDescription == null || datasetDescription.isBlank() ? "Not provided" : datasetDescription,
                profileJson,
                summaryJson
        );

        Map<String, Object> field = object(Map.of(
                "column", STRING,
                "type", Map.of("type", "string", "enum", List.of("string", "integer", "number")),
                "format", Map.of("type", List.of("string", "null")),
                "enum", array(STRING),
                "minimum", Map.of("type", List.of("number", "null")),
                "maximum", Map.of("type", List.of("number", "null")),
                "pattern", Map.of("type", List.of("string", "null")),
                "required", Map.of("type", "boolean"),
                "description", STRING,
                "rationale", STRING
        ));

        return ask(prompt, "schema_suggestion", object(Map.of("fields", array(field))), 2500);
    }

    private String ask(String prompt, String schemaName, Map<String, Object> schema, int maxTokens) {
        Map<String, Object> request = Map.of(
                "model", model,
                "messages", List.of(Map.of("role", "user", "content", prompt)),
                "response_format", Map.of(
                        "type", "json_schema",
                        "json_schema", Map.of("name", schemaName, "strict", true, "schema", schema)),
                "temperature", 0.0,
                "max_tokens", maxTokens,
                "stream", false
        );

        JsonNode response = restClient.post()
                .uri("/v1/chat/completions")
                .body(request)
                .retrieve()
                .body(JsonNode.class);

        if (response == null) {
            throw new IllegalStateException("The AI returned an empty response.");
        }
        if ("length".equals(response.path("choices").path(0).path("finish_reason").asText(""))) {
            throw new IllegalStateException("The AI response was cut off (max_tokens).");
        }
        String content = response.path("choices").path(0).path("message").path("content").asText();
        if (content.isBlank()) {
            throw new IllegalStateException("The AI returned an empty answer.");
        }
        return content;
    }

    private static Map<String, Object> object(Map<String, Object> properties) {
        return Map.of(
                "type", "object",
                "properties", properties,
                "required", List.copyOf(properties.keySet()),
                "additionalProperties", false);
    }

    private static Map<String, Object> array(Map<String, Object> items) {
        return Map.of("type", "array", "items", items);
    }
}