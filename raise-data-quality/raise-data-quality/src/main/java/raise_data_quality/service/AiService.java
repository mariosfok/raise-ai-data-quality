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
}
