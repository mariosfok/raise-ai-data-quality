package raise_data_quality.dto;

import raise_data_quality.service.schema.SchemaValidationService.FieldRationale;
import tools.jackson.databind.JsonNode;

import java.util.List;

/**
 * What the frontend gets back from /api/schema/suggest.
 *
 * source:
 *   "discovered"   – a maDMP with a payload_schema was uploaded or found in a repository
 *   "ai_suggested" – no maDMP was found, the AI suggested one and Java checked it
 *   "none"         – nothing could be found or suggested; use the checks without maDMP
 */
public record SchemaSuggestion(
        String source,
        boolean requiresConfirmation,
        JsonNode madmp,
        JsonNode payloadSchema,
        List<FieldRationale> rationales,
        List<String> adjustments,
        List<String> warnings
) {

    public static SchemaSuggestion discovered(JsonNode payloadSchema, List<String> warnings) {
        return new SchemaSuggestion("discovered", false, null, payloadSchema,
                List.of(), List.of(), warnings);
    }

    public static SchemaSuggestion none(List<String> warnings) {
        return new SchemaSuggestion("none", false, null, null,
                List.of(), List.of(), warnings);
    }
}