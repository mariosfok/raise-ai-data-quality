package raise_data_quality.service.discovery;

import org.springframework.stereotype.Service;
import raise_data_quality.service.AiService;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;

@Service
public class MetadataMatchingService {

    private final AiService aiService;
    private final ObjectMapper objectMapper;

    public MetadataMatchingService(
            AiService aiService,
            ObjectMapper objectMapper
    ) {
        this.aiService = aiService;
        this.objectMapper = objectMapper;
    }

    public JsonNode match(String profileJson, JsonNode records)
            throws IOException {

        ArrayNode candidates = objectMapper.createArrayNode();

        if (records == null || !records.isArray()) {
            throw new IllegalArgumentException(
                    "Repository records must be an array."
            );
        }

        for (JsonNode record : records) {

            JsonNode metadata = record.path("metadata");

            ObjectNode candidate = objectMapper.createObjectNode();

            candidate.put("recordId", record.path("id").asString(""));
            candidate.put("doi", record.path("doi").asString(""));
            candidate.put("title", metadata.path("title").asString(""));
            candidate.put("description",
                    metadata.path("description").asString(""));

            // Include keywords when they are available.
            candidate.set(
                    "keywords",
                    metadata.path("keywords").isArray()
                            ? metadata.path("keywords").deepCopy()
                            : objectMapper.createArrayNode()
            );

            // Include filenames, but do not download files yet.
            ArrayNode filenames = objectMapper.createArrayNode();
            JsonNode files = record.path("files");

            if (files.isArray()) {
                for (JsonNode file : files) {
                    String filename = file.path("key").asString("");

                    if (!filename.isBlank()) {
                        filenames.add(filename);
                    }
                }
            }

            candidate.set("filenames", filenames);
            candidates.add(candidate);
        }

        String candidatesJson =
                objectMapper.writeValueAsString(candidates);

        System.out.println("=== ZENODO CANDIDATES SENT TO AI ===");
        System.out.println(candidatesJson);
        System.out.println("===================================");

        String matchingResult = aiService.matchMetadataCandidates(
                profileJson,
                candidatesJson
        );

        return objectMapper.readTree(matchingResult);
    }
}