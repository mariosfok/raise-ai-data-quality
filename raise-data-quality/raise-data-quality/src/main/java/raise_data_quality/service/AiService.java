package raise_data_quality.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class AiService {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private static final Map<String, Object> STRING = Map.of("type", "string");
    private static final Map<String, Object> NUMBER = Map.of("type", "number");
    private static final Map<String, Object> INTEGER = Map.of("type", "integer");

    private final RestClient restClient;
    private final String model;

    public AiService(@Value("${ai.base-url}") String baseUrl,
                     @Value("${ai.model}") String model) {
        this.model = model;

        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(Duration.ofSeconds(180));

        this.restClient = RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(factory)
                .build();
    }

    // For each CSV column: the matching maDMP field and the role of the column.
    public String describeColumns(String summaryJson, String schemaJson) {
        String prompt = """
                You get the columns of a CSV dataset and the payload schema of its data management plan.

                Columns (number of empty cells, distinct values, how many values are numbers,
                and the most frequent values with their counts):
                %s

                Payload schema:
                %s

                For every column decide:
                1. schemaField: the field of the payload schema that this column holds,
                   or null if there is none. Look at the name and at the values.
                2. role, one of:
                   - identifier: a key that is different for every record, like an id
                   - measurement: a measured number or a count
                   - category: a label with a few values that repeat
                   - date: a date or timestamp
                   - text: anything else, like free text
                3. confidence from 0 to 1 for the schemaField (0.9 or more means clearly the same thing).

                Use the exact column names. Never invent fields that are not in the schema.
                """.formatted(summaryJson, schemaJson);

        Map<String, Object> column = object(Map.of(
                "column", STRING,
                "schemaField", Map.of("type", List.of("string", "null")),
                "role", Map.of("type", "string",
                        "enum", List.of("identifier", "measurement", "category", "date", "text")),
                "confidence", NUMBER));

        return ask(prompt, "columns", object(Map.of("columns", array(column))), 2500);
    }

    // A short note for every finding and a summary of the whole dataset.
    public String explain(String findingsJson, String scoresJson) {
        String prompt = """
                Below are the data quality problems found in a CSV dataset, and a score per
                quality dimension (1.0 means no problems, null means it was not checked).

                Problems, each with an index:
                %s

                Scores:
                %s

                For every problem write a note of at most two short sentences: why it matters
                and how to fix it. Use only the information above. Do not mention row numbers.
                Then write a report of two or three sentences about the overall quality of the dataset.
                """.formatted(findingsJson, scoresJson);

        Map<String, Object> item = object(Map.of("index", INTEGER, "note", STRING));

        return ask(prompt, "explanations",
                object(Map.of("report", STRING, "items", array(item))), 8128);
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

    // in strict mode every property has to be listed as required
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


    // Analyzes the meaning of CSV columns using the dataset profile and metadata.
    // This method does not perform data quality validation.
    public String analyzeMetadata(
            String profileJson,
            String datasetTitle,
            String datasetDescription,
            String existingSchemaJson
    ) {

        String prompt = """
                You are an AI metadata analysis assistant.

                Your task is to understand a dataset and its CSV columns.
                Analyze the dataset profile and available metadata.

                Dataset title:
                %s

                Dataset description:
                %s

                CSV profile:
                %s

                Existing maDMP payload schema:
                %s

                For each CSV column, identify:

                1. column: the exact original CSV column name.
                2. inferredMeaning: a short explanation of what the column represents.
                3. inferredDataType: the most likely data type based on its values.
                   Choose one of: string, integer, number, date, boolean, unknown.
                4. semanticType: the conceptual role of the column.
                   Choose one of: identifier, measurement, category, date, text, unknown.
                5. confidence: a number between 0 and 1.
                6. evidence: explain briefly which column names, values or metadata
                   support your interpretation.

                Also provide:
                - datasetSummary: a concise description of the dataset.
                - metadataObservations: important information found in the metadata.
                - uncertainties: things that cannot be determined confidently.

                Rules:
                - Use the actual CSV column names.
                - Base your conclusions on the supplied profile and metadata.
                - Do not invent information that is not supported by the input.
                - Distinguish inferred meaning from confirmed metadata.
                - If information is insufficient, use "unknown" and explain why.
                - Do not report data quality findings.
                - Do not generate validation rules or modify the dataset.
                - Do not invent a maDMP schema if none is provided.
                """.formatted(
                datasetTitle == null || datasetTitle.isBlank()
                        ? "Not provided" : datasetTitle,
                datasetDescription == null || datasetDescription.isBlank()
                        ? "Not provided" : datasetDescription,
                profileJson,
                existingSchemaJson == null || existingSchemaJson.isBlank()
                        ? "No maDMP payload_schema was found." : existingSchemaJson
        );

        Map<String, Object> column = object(Map.of(
                "column", STRING,
                "inferredMeaning", STRING,
                "inferredDataType", Map.of(
                        "type", "string",
                        "enum", List.of(
                                "string", "integer", "number",
                                "date", "boolean", "unknown"
                        )
                ),
                "semanticType", Map.of(
                        "type", "string",
                        "enum", List.of(
                                "identifier", "measurement", "category",
                                "date", "text", "unknown"
                        )
                ),
                "confidence", NUMBER,
                "evidence", STRING
        ));

        Map<String, Object> responseSchema = object(Map.of(
                "datasetSummary", STRING,
                "columns", array(column),
                "metadataObservations", array(STRING),
                "uncertainties", array(STRING)
        ));

        return ask(prompt, "metadata_analysis", responseSchema, 5000);
    }

    // Suggests the rules of a payload schema for a dataset that has no maDMP.
    // The AI returns a list of fields (fixed shape, so strict mode works);
    // Java builds the JSON Schema from it and checks every rule against the data.
    public String suggestSchema(
            String profileJson,
            String summaryJson,
            String datasetTitle,
            String datasetDescription
    ) {

        String prompt = """
                You help write the payload schema of a machine-actionable data management plan (maDMP)
                for a CSV dataset that does not have one.

                Dataset title:
                %s

                Dataset description:
                %s

                Column profile (inferred type, empty cells, distinct values, counts per type):
                %s

                Most frequent values per column:
                %s

                For every column propose one field:
                - column: the exact CSV column name.
                - type: string, integer or number. Yes/no or true/false columns are string with an enum.
                - format: "date" if the column holds dates, otherwise null.
                - enum: the allowed values, ONLY for a category column with a small fixed set of labels.
                  Use the spelling that appears most often in the data. Otherwise an empty list.
                - minimum / maximum: ONLY limits that follow from the meaning of the column
                  (a length or a count cannot be negative, a percentage is 0 to 100, a month is 1 to 12).
                  Never copy the smallest or largest value of the data. Otherwise null.
                - pattern: a regular expression ONLY for identifiers or codes with a clear fixed format.
                  Otherwise null.
                - required: true if every record should have a value in this column.
                - description: one short sentence about what the column holds.
                - rationale: one short sentence about which names, values or metadata support these rules.

                Use only the information above. Do not invent columns.
                """.formatted(
                datasetTitle == null || datasetTitle.isBlank()
                        ? "Not provided" : datasetTitle,
                datasetDescription == null || datasetDescription.isBlank()
                        ? "Not provided" : datasetDescription,
                profileJson,
                summaryJson
        );

        Map<String, Object> field = object(Map.of(
                "column", STRING,
                "type", Map.of("type", "string",
                        "enum", List.of("string", "integer", "number")),
                "format", Map.of("type", List.of("string", "null")),
                "enum", array(STRING),
                "minimum", Map.of("type", List.of("number", "null")),
                "maximum", Map.of("type", List.of("number", "null")),
                "pattern", Map.of("type", List.of("string", "null")),
                "required", Map.of("type", "boolean"),
                "description", STRING,
                "rationale", STRING
        ));

        return ask(prompt, "schema_suggestion",
                object(Map.of("fields", array(field))), 4000);
    }

    // Looks for problems that need meaning to be seen. The rules of the maDMP
    // (types, limits, allowed values, missing cells, duplicate ids) are checked in Java.
    // Row numbers are not asked for: Java finds the rows of the value itself.

    // Looks for semantic consistency and plausibility issues using AI.
    public String assessDataQuality(String profileJson, String metadataJson, String schemaJson) {


        String prompt = """
                You are an AI-powered Data Quality Assessment system.
                
                Your task is to analyze the quality of a CSV dataset using:
                - A profile of its columns, computed over the dataset.
                - Dataset metadata, when available.
                - The maDMP payload schema, when available.
                
                COLUMN PROFILE:
                %s
                
                DATASET METADATA (may be empty):
                %s
                
                OPTIONAL maDMP PAYLOAD SCHEMA (may be empty):
                %s
                
                IMPORTANT CONTEXT RULES:
                - The maDMP schema is optional. Do not assume a schema exists.
                - When a schema is provided, use it as an additional source of expected structure and constraints.
                - When no schema is provided, use metadata and the actual data profile to assess quality.
                - Do not invent requirements, allowed values, units or ranges that are not supported by the metadata, schema or data evidence.
                
                YOUR TASK:
                Evaluate the dataset for:
                
                1. SEMANTIC CONSISTENCY
                Identify potential inconsistencies in values that may
                represent the same real-world concept.
                
                Examine:
                - Different capitalization.
                - Minor spelling mistakes.
                - Missing or additional characters.
                - Inconsistent naming conventions.
                - Different representations of the same category.
                
                2. PLAUSIBILITY
                Identify values or patterns that appear unusual,
                unrealistic or semantically unreasonable.
                
                Consider:
                - The meaning of each column.
                - The dataset description and schema.
                - The distribution and frequency of values.
                - Relationships between values, when supported by the profile.
                - Whether a value is unusual in its actual context.
                
                3. COMPLETENESS
                Identify missing or incomplete information,
                particularly in fields expected to contain data.
                
                4. VALIDITY
                Identify values that appear incompatible with the
                expected data types, formats or schema constraints.
                
                5. UNIQUENESS
                Identify potential duplicate identifiers or records.
                
                EVIDENCE REQUIREMENTS:
                
                - Every finding must be supported by evidence in the input.
                - Never invent values, spelling mistakes or differences.
                - For consistency findings, identify at least TWO
                  different values that may represent the same concept.
                - Copy both values exactly as they appear in the profile.
                - If two values are identical, they are not inconsistent.
                - Different categories do not automatically indicate
                  a consistency problem.
                - Do not assume that a rare value is incorrect.
                - Do not assume that an unusual value is necessarily wrong.
                - Explain why the evidence suggests a potential problem.
                - If the profile does not provide enough evidence,
                  do not report the finding.
                - Never invent row numbers.
                - Do not automatically correct or modify the data.
                
                IMPORTANT:
                A possible anomaly is not necessarily an error.
                Distinguish between confirmed violations and
                potential issues that require human review.
                
                Do not repeat the same underlying issue.
                Prefer fewer well-supported findings over speculative ones.
                If no problems are supported by the available evidence,
                return an empty findings array.
                
                OUTPUT REQUIREMENTS:
                
                For every finding provide:
                - dimension: consistency, plausibility, completeness,
                  validity or uniqueness.
                - issue: a short descriptive title.
                - column: exact original CSV column name.
                - value: exact suspicious value, or null for a
                  dataset-level issue.
                - explanation: explain the evidence and why it matters.
                  For consistency, explicitly mention the other value
                  being compared.
                - severity: low, medium or high.
                
                Return only the required structured JSON.
                
                
                            STRICT DATA QUALITY RULES:
                
                            1. Use only the supplied CSV profile, metadata and payload schema.
                               Never invent values, statistics, row counts or missing-value percentages.
                
                            2. Missing values:
                               - Use the exact empty count and missing percentage from the CSV profile.
                               - Never calculate or estimate missing counts from metadata alone.
                               - If metadata contradicts the CSV profile, report the contradiction using
                                 the exact supplied numbers.
                               - If the profile does not provide enough evidence, do not report the issue.
                
                            3. Outliers and plausibility:
                               - Do not classify a value as an outlier merely because it appears
                                 multiple times or differs from another row.
                               - If metadata or schema defines a numeric range, compare the value
                                 against that range.
                               - A value within the defined range must not be reported as a
                                 range violation.
                               - Do not invent expected ranges based on assumptions.
                               - If there is insufficient evidence, do not report an issue.
                
                            4. Every finding must refer to an actual value in the supplied profile.
                               Do not invent sample values.
                
                            5. Prefer fewer well-supported findings over speculative findings.
                               Return an empty findings array when no reliable issue is identified.
                
                """.formatted(profileJson, metadataJson, schemaJson);

        Map<String, Object> finding = object(Map.of(
                "dimension", Map.of(
                        "type", "string",
                        "enum", List.of(
                                "completeness",
                                "validity",
                                "uniqueness",
                                "consistency",
                                "plausibility"
                        )
                ),
                "issue", STRING,
                "column", STRING,
                "value", Map.of("type", List.of("string", "null")),
                "explanation", STRING,
                "severity", Map.of(
                        "type", "string",
                        "enum", List.of("low", "medium", "high")
                )
        ));

        return ask(
                prompt,
                "data_quality_assessment",
                object(Map.of("findings", array(finding))),
                3000
        );
    }


    // Generates a conservative payload schema when the maDMP has no suitable schema.
// AI suggests field names, types and descriptions.
// Java constructs the actual JSON Schema.
    public String generatePayloadSchema(
            String profileJson,
            String datasetMetadataJson) {

        String systemPrompt = """
            You are an expert in scientific data management
            and JSON Schema generation.

            Your task is to infer a conservative payload schema
            for a CSV dataset using its profile and maDMP metadata.

            RULES:

            - Include every CSV column exactly once.
            - "column" must be the exact original CSV column name.
            - "field" must be a meaningful snake_case field name.
            - Use only these types: string, integer, number.
            - Use "string" for identifiers and categorical values.
            - Use "number" for decimal measurements.
            - Use "integer" only when the evidence supports it.
            - Use format "date-time" only for clearly identifiable
              date-time columns. Otherwise return null.
            - Provide a short description of each field.
            - Do not invent required fields.
            - Do not invent enum values.
            - Do not invent minimum or maximum values.
            - Do not assume empty values are invalid.
            - Do not infer scientific restrictions without evidence.
            - Base your decisions on the supplied profile and metadata.
            - If uncertain about a type, use string.
            - Return only the requested structured JSON.
            """;

        String userPrompt = """
            Generate a conservative payload schema for this dataset.

            CSV PROFILE:
            %s

            SELECTED DATASET METADATA:
            %s
            """.formatted(profileJson, datasetMetadataJson);

        Map<String, Object> field = object(Map.of(
                "column", STRING,
                "field", STRING,
                "type", Map.of(
                        "type", "string",
                        "enum", List.of("string", "integer", "number")
                ),
                "format", Map.of(
                        "type", List.of("string", "null")
                ),
                "description", STRING
        ));

        Map<String, Object> responseSchema = object(Map.of(
                "fields", array(field)
        ));

        String fieldsJson = askWithSystemPrompt(
                systemPrompt,
                userPrompt,
                "payload_schema_fields",
                responseSchema,
                4000
        );

        try {
            JsonNode response = objectMapper.readTree(fieldsJson);
            JsonNode fields = response.path("fields");

            if (!fields.isArray() || fields.isEmpty()) {
                throw new IllegalStateException(
                        "AI did not generate any schema fields.");
            }

            Map<String, Object> properties = new LinkedHashMap<>();

            for (JsonNode fieldNode : fields) {

                String fieldName = fieldNode.path("field").asText("").trim();
                String type = fieldNode.path("type").asText("").trim();
                String format = fieldNode.path("format").asText("");

                if (fieldName.isBlank()) {
                    throw new IllegalStateException(
                            "AI generated a schema field without a name.");
                }

                if (!List.of("string", "integer", "number").contains(type)) {
                    throw new IllegalStateException(
                            "AI generated an unsupported field type: " + type);
                }

                if (properties.containsKey(fieldName)) {
                    throw new IllegalStateException(
                            "AI generated a duplicate schema field: " + fieldName);
                }

                Map<String, Object> property = new LinkedHashMap<>();

                property.put("type", type);

                if ("date-time".equals(format) && "string".equals(type)) {
                    property.put("format", "date-time");
                }

                String description = fieldNode.path("description").asText("");

                if (!description.isBlank()) {
                    property.put("description", description);
                }

                properties.put(fieldName, property);
            }

            Map<String, Object> payloadSchema = new LinkedHashMap<>();

            payloadSchema.put("$schema",
                    "https://json-schema.org/draft/2020-12/schema");
            payloadSchema.put("type", "object");
            payloadSchema.put("properties", properties);
            payloadSchema.put("required", List.of());
            payloadSchema.put("additionalProperties", false);

            return objectMapper.writeValueAsString(payloadSchema);

        } catch (Exception e) {
            throw new IllegalStateException(
                    "Could not build payload schema from AI response.", e);
        }
    }
    private String askWithSystemPrompt(
            String systemPrompt,
            String userPrompt,
            String schemaName,
            Map<String, Object> schema,
            int maxTokens) {

        Map<String, Object> request = Map.of(
                "model", model,
                "messages", List.of(
                        Map.of(
                                "role", "system",
                                "content", systemPrompt
                        ),
                        Map.of(
                                "role", "user",
                                "content", userPrompt
                        )
                ),
                "response_format", Map.of(
                        "type", "json_schema",
                        "json_schema", Map.of(
                                "name", schemaName,
                                "strict", true,
                                "schema", schema
                        )
                ),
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
            throw new IllegalStateException(
                    "The AI returned an empty response.");
        }

        if ("length".equals(
                response.path("choices").path(0)
                        .path("finish_reason").asText(""))) {

            throw new IllegalStateException(
                    "The AI response was cut off (max_tokens).");
        }

        String content = response.path("choices")
                .path(0)
                .path("message")
                .path("content")
                .asText("");

        if (content.isBlank()) {
            throw new IllegalStateException(
                    "The AI returned an empty answer.");
        }

        return content;
    }
}