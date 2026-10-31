
package raise_data_quality.service.ai;

import org.springframework.stereotype.Service;
import raise_data_quality.quality.CsvTable;
import raise_data_quality.service.AiService;
import raise_data_quality.service.CsvProfilerService;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Service
public class MetadataAnalysisService {

    private final CsvProfilerService csvProfilerService;
    private final AiService aiService;
    private final ObjectMapper objectMapper;

    public MetadataAnalysisService(
            CsvProfilerService csvProfilerService,
            AiService aiService,
            ObjectMapper objectMapper
    ) {
        this.csvProfilerService = csvProfilerService;
        this.aiService = aiService;
        this.objectMapper = objectMapper;
    }

    public JsonNode analyze(
            String filename,
            CsvTable table,
            String datasetTitle,
            String datasetDescription,
            JsonNode payloadSchema
    ) {

        // 1. Generate a statistical profile of the CSV.
        var profile = csvProfilerService.profile(filename, table);

        try {
            // 2. Convert the profile into JSON for the AI.
            String profileJson =
                    objectMapper.writeValueAsString(profile);

            // 3. Convert the optional schema into JSON.
            String schemaJson = payloadSchema == null
                    ? null
                    : objectMapper.writeValueAsString(payloadSchema);

            // 4. Ask the AI to interpret the dataset.
            String analysisJson = aiService.analyzeMetadata(
                    profileJson,
                    datasetTitle,
                    datasetDescription,
                    schemaJson
            );

            // 5. Return the AI response as structured JSON.
            return objectMapper.readTree(analysisJson);

        } catch (Exception exception) {
            throw new IllegalStateException(
                    "Could not complete metadata analysis.",
                    exception
            );
        }
    }
    public String createProfileJson(
            String filename,
            CsvTable table
    ) {
        try {
            var profile = csvProfilerService.profile(filename, table);
            return objectMapper.writeValueAsString(profile);

        } catch (Exception exception) {
            throw new IllegalStateException(
                    "Could not create the dataset profile.",
                    exception
            );
        }
    }
}
