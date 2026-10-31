package raise_data_quality.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import tools.jackson.databind.JsonNode;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.Map;

@Service
public class AiService {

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

    // Performs AI-based data quality analysis using the dataset,
    // its profile and the available metadata schema.
    public String analyzeDataQuality(
            String profileJson,
            String recordsJson,
            String schemaJson
    ) {
        String prompt = """
                You are an AI data quality analyst.

                Your task is to independently analyze the supplied dataset
                and identify potential data quality problems.

                Dataset profile:
                %s

                Dataset records:
                %s

                maDMP payload schema:
                %s

                Analyze the data using these quality dimensions:

                1. completeness:
                   Missing, empty or incomplete values.

                2. validity:
                   Values that violate the declared schema, data types,
                   formats, ranges or other explicit constraints.

                3. uniqueness:
                   Duplicate identifiers or duplicate records when
                   the available information supports that conclusion.

                4. consistency:
                   Inconsistent category labels, formats, representations
                   or values that appear contradictory within the dataset.

                5. timeliness:
                   Outdated or temporally inconsistent data, but only when
                   the supplied metadata or dataset provides evidence
                   about expected dates or update frequency.

                For every finding provide:
                - dimension: one of the five dimensions above.
                - row: the 1-based data row number, excluding the CSV header.
                  Use 0 when the finding concerns the entire dataset.
                - column: the exact CSV column name, or an empty string
                  for dataset-level findings.
                - value: the exact problematic value, or an empty string
                  when not applicable.
                - issue: a short issue title.
                - explanation: why this may be a quality problem.
                - suggestion: a practical recommendation.
                - severity: low, medium or high.
                - confidence: a number between 0 and 1.

                Important rules:
                - Analyze the actual supplied records, not just column names.
                - Use exact CSV column names and exact values.
                - Never invent rows, values, schema fields or constraints.
                - Do not assume a value is invalid merely because it is unusual.
                - Do not invent minimum or maximum limits when none are supplied.
                - Distinguish confirmed problems from possible anomalies.
                - Do not report the same problem multiple times.
                - If there is insufficient evidence, report the uncertainty
                  instead of inventing a finding.
                - A finding must be supported by the supplied data or metadata.
                - Only report findings for records actually supplied.
                - Return valid JSON matching the required response schema.
                """.formatted(profileJson, recordsJson, schemaJson);

        Map<String, Object> finding = object(Map.of(
                "dimension", Map.of(
                        "type", "string",
                        "enum", List.of(
                                "completeness",
                                "validity",
                                "uniqueness",
                                "consistency",
                                "timeliness"
                        )
                ),
                "row", INTEGER,
                "column", STRING,
                "value", STRING,
                "issue", STRING,
                "explanation", STRING,
                "suggestion", STRING,
                "severity", Map.of(
                        "type", "string",
                        "enum", List.of("low", "medium", "high")
                ),
                "confidence", NUMBER
        ));

        Map<String, Object> responseSchema = object(Map.of(
                "findings", array(finding),
                "observations", array(STRING),
                "uncertainties", array(STRING)
        ));

        return ask(prompt, "data_quality_analysis", responseSchema, 5000);
    }
    // Suggests a payload schema based on the dataset profile
// and the AI metadata analysis.
    public String suggestPayloadSchema(
            String profileJson,
            String metadataAnalysisJson
    ) {
        String prompt = """
            You are an expert in dataset metadata and JSON Schema.

            Your task is to suggest a JSON Schema payload for the
            supplied CSV dataset.

            Dataset profile:
            %s

            Metadata analysis:
            %s

            For every CSV column, suggest:
            - column: the exact original CSV column name.
            - type: one of string, integer, number, boolean.
            - description: a short description of the field.
            - confidence: a number between 0 and 1.
            - evidence: why this type was selected.

            Important rules:
            - Include every column from the CSV profile.
            - Never rename or invent CSV columns.
            - Consider both column names and actual value distributions.
            - Distinguish the intended data type from incorrectly formatted
              individual values.
            - For example, if a column represents a measurement and most
              values are numeric, do not classify the entire column as
              string just because one value contains text.
            - Use integer only when values are whole numbers.
            - Use number for decimal or other numeric measurements.
            - Use string for identifiers only when their representation
              is textual or leading zeros must be preserved.
            - Do not invent minimum or maximum constraints.
            - Do not assume that a field is required.
            - If uncertain, choose the most reasonable type and explain
              the uncertainty in evidence.
            - Return valid JSON matching the required response schema.
            """.formatted(profileJson, metadataAnalysisJson);

        Map<String, Object> column = object(Map.of(
                "column", STRING,
                "type", Map.of(
                        "type", "string",
                        "enum", List.of(
                                "string", "integer", "number", "boolean"
                        )
                ),
                "description", STRING,
                "confidence", NUMBER,
                "evidence", STRING
        ));

        Map<String, Object> responseSchema = object(Map.of(
                "columns", array(column),
                "uncertainties", array(STRING)
        ));

        return ask(
                prompt,
                "schema_suggestion",
                responseSchema,
                3000
        );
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
                object(Map.of("report", STRING, "items", array(item))), 3000);
    }
    // Compares a CSV dataset with repository records to identify
// whether one of them represents the same or a sufficiently
// relevant dataset.
    public String matchMetadataCandidates(
            String profileJson,
            String candidatesJson
    ) {
        String prompt = """
            You are a dataset metadata matching assistant.

            Your task is to determine whether any of the repository
            records below represents the same dataset as the supplied CSV,
            or is sufficiently relevant to provide its metadata.

            CSV dataset profile:
            %s

            Zenodo candidate records:
            %s

            Evaluate each candidate using:
            1. Dataset subject and purpose.
            2. Column names and their meaning.
            3. Dataset description and keywords.
            4. Available filenames.
            5. Whether the candidate appears to contain the same dataset,
               rather than merely discussing a related topic.

            Important rules:
            - Compare the actual dataset characteristics, not just titles.
            - A shared word or topic is not enough to establish a match.
            - Prefer candidates whose description, columns or filenames
              provide evidence of the same dataset.
            - Do not assume that a candidate contains data just because
              its title sounds relevant.
            - Select only a record whose ID appears in the supplied candidates.
            - Never invent a record ID or dataset characteristics.
            - You may reject all candidates if none is sufficiently relevant.
            - If the evidence is weak or ambiguous, reject the candidates.
            - Confidence must reflect the strength of the available evidence.
            - If isRelevant is false, selectedRecordId must be null.
            - If isRelevant is true, selectedRecordId must contain the
              exact ID of the selected candidate.
            - Return valid JSON matching the required response schema.
            """.formatted(profileJson, candidatesJson);

        Map<String, Object> responseSchema = object(Map.of(
                "selectedRecordId", Map.of(
                        "type", List.of("string", "null")
                ),
                "isRelevant", Map.of("type", "boolean"),
                "confidence", NUMBER,
                "reason", STRING,
                "matchedCharacteristics", array(STRING)
        ));

        return ask(
                prompt,
                "metadata_matching",
                responseSchema,
                1500
        );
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

        return ask(prompt, "metadata_analysis", responseSchema, 3000);
    }

}
