package raise_data_quality.service.ai;

import org.springframework.stereotype.Service;
import raise_data_quality.quality.CsvTable;
import raise_data_quality.service.AiService;
import raise_data_quality.service.CsvProfilerService;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.util.HashMap;
import java.util.Map;

@Service
public class SchemaSuggestionService {

    private final CsvProfilerService csvProfilerService;
    private final AiService aiService;
    private final ObjectMapper objectMapper;

    public SchemaSuggestionService(
            CsvProfilerService csvProfilerService,
            AiService aiService,
            ObjectMapper objectMapper
    ) {
        this.csvProfilerService = csvProfilerService;
        this.aiService = aiService;
        this.objectMapper = objectMapper;
    }

    public JsonNode suggest(
            String filename,
            CsvTable table,
            JsonNode metadataAnalysis
    ) {
        try {
            // 1. Generate the CSV profile.
            var profile = csvProfilerService.profile(filename, table);

            // 2. Convert inputs to JSON.
            String profileJson =
                    objectMapper.writeValueAsString(profile);

            String metadataJson =
                    objectMapper.writeValueAsString(metadataAnalysis);

            // 3. Ask the AI to suggest the column types.
            String suggestionJson = aiService.suggestPayloadSchema(
                    profileJson,
                    metadataJson
            );

            JsonNode suggestions =
                    objectMapper.readTree(suggestionJson);

            // 4. Build the JSON Schema in Java.
            ObjectNode result = objectMapper.createObjectNode();

            ObjectNode payloadSchema =
                    result.putObject("payload_schema");

            payloadSchema.put("type", "object");

            ObjectNode properties =
                    payloadSchema.putObject("properties");

            Map<String, JsonNode> suggestionsByColumn = new HashMap<>();

            for (JsonNode columnSuggestion :
                    suggestions.path("columns")) {

                String columnName =
                        columnSuggestion.path("column").asText("");

                if (!columnName.isBlank()) {
                    suggestionsByColumn.put(
                            columnName,
                            columnSuggestion
                    );
                }
            }

            // Use the original CSV headers as the source of truth.
            ArrayNode columnSuggestions =
                    result.putArray("columnSuggestions");

            for (String columnName : table.header()) {

                JsonNode suggestion =
                        suggestionsByColumn.get(columnName);

                String suggestedType = suggestion == null
                        ? "string"
                        : suggestion.path("type").asText("string");

                String description = suggestion == null
                        ? "No AI description available."
                        : suggestion.path("description").asText("");

                double confidence = suggestion == null
                        ? 0.0
                        : suggestion.path("confidence").asDouble(0.0);

                String evidence = suggestion == null
                        ? "No AI suggestion was returned for this column."
                        : suggestion.path("evidence").asText("");

                ObjectNode property =
                        properties.putObject(columnName);

                property.put("type", normalizeType(suggestedType));

                if (!description.isBlank()) {
                    property.put("description", description);
                }

                // Keep the AI suggestion and its evidence
                // separate from the actual payload schema.
                ObjectNode columnResult =
                        columnSuggestions.addObject();

                columnResult.put("column", columnName);
                columnResult.put("suggestedType", suggestedType);
                columnResult.put("confidence", confidence);
                columnResult.put("evidence", evidence);
            }

            payloadSchema.put("additionalProperties", false);

            // 5. Preserve the AI uncertainties.
            result.set(
                    "uncertainties",
                    suggestions.path("uncertainties").isArray()
                            ? suggestions.path("uncertainties")
                            : objectMapper.createArrayNode()
            );

            return result;

        } catch (Exception exception) {
            throw new IllegalStateException(
                    "Could not generate a payload schema suggestion.",
                    exception
            );
        }
    }

    private String normalizeType(String type) {
        return switch (type) {
            case "integer", "number", "boolean", "string" -> type;
            default -> "string";
        };
    }
}