package raise_data_quality.dto;

import tools.jackson.databind.JsonNode;

import java.util.List;

public record MetadataDiscoveryResult(
        boolean metadataFound,
        boolean madmpFound,
        String repository,
        String recordId,
        String doi,
        String title,
        String description,
        String recordUrl,
        JsonNode payloadSchema,
        List<String> warnings,

        // New fields for AI fallback
        JsonNode metadataAnalysis,
        JsonNode schemaSuggestion,
        String schemaSource
) {
}