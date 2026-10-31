
package raise_data_quality.service.discovery;

import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Service
public class MetadataParserService {

    private final ObjectMapper objectMapper;

    public MetadataParserService(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public JsonNode parse(String json) {

        if (json == null || json.isBlank()) {
            return null;
        }

        try {
            return objectMapper.readTree(json);
        } catch (Exception exception) {
            return null;
        }
    }

    public JsonNode findPayloadSchema(JsonNode document) {

        if (document == null || document.isNull()) {
            return null;
        }

        if (document.has("payload_schema")) {
            return document.get("payload_schema");
        }

        if (document.isContainer()) {

            for (JsonNode child : document) {

                JsonNode result = findPayloadSchema(child);

                if (result != null) {
                    return result;
                }
            }
        }

        return null;
    }
}
