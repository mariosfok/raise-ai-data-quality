
package raise_data_quality.controller;

import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import raise_data_quality.quality.CsvTable;
import raise_data_quality.service.ai.MetadataAnalysisService;
import raise_data_quality.service.ai.SchemaSuggestionService;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

@RestController
@RequestMapping("/api/metadata")
public class MetadataAnalysisController {

    private final MetadataAnalysisService metadataAnalysisService;
    private final SchemaSuggestionService schemaSuggestionService;
    private final ObjectMapper objectMapper;

    public MetadataAnalysisController(
            MetadataAnalysisService metadataAnalysisService,
            SchemaSuggestionService schemaSuggestionService,
            ObjectMapper objectMapper
    ) {
        this.metadataAnalysisService = metadataAnalysisService;
        this.schemaSuggestionService = schemaSuggestionService;
        this.objectMapper = objectMapper;
    }

    @PostMapping(
            value = "/analyze",
            consumes = MediaType.MULTIPART_FORM_DATA_VALUE
    )
    public JsonNode analyze(
            @RequestParam("file") MultipartFile file,
            @RequestParam(required = false) String datasetTitle,
            @RequestParam(required = false) String datasetDescription,
            @RequestParam(required = false) String payloadSchema
    ) throws IOException {

        validateFile(file);

        CsvTable table = parseCsv(file);
        JsonNode schema = parseSchema(payloadSchema);

        return metadataAnalysisService.analyze(
                file.getOriginalFilename(),
                table,
                datasetTitle,
                datasetDescription,
                schema
        );
    }

    @PostMapping(
            value = "/suggest-schema",
            consumes = MediaType.MULTIPART_FORM_DATA_VALUE
    )
    public JsonNode suggestSchema(
            @RequestParam("file") MultipartFile file,
            @RequestParam(required = false) String datasetTitle,
            @RequestParam(required = false) String datasetDescription
    ) throws IOException {

        validateFile(file);

        CsvTable table = parseCsv(file);

        // 1. Analyze the dataset metadata.
        JsonNode metadataAnalysis = metadataAnalysisService.analyze(
                file.getOriginalFilename(),
                table,
                datasetTitle,
                datasetDescription,
                null
        );

        // 2. Generate a payload schema suggestion.
        JsonNode schemaSuggestion = schemaSuggestionService.suggest(
                file.getOriginalFilename(),
                table,
                metadataAnalysis
        );

        // 3. Return both results.
        ObjectNode response = objectMapper.createObjectNode();

        response.set("metadataAnalysis", metadataAnalysis);
        response.set("schemaSuggestion", schemaSuggestion);

        return response;
    }

    private void validateFile(MultipartFile file) {

        if (file.isEmpty()) {
            throw new IllegalArgumentException("CSV file is empty.");
        }

        if (file.getOriginalFilename() == null ||
                !file.getOriginalFilename().toLowerCase().endsWith(".csv")) {
            throw new IllegalArgumentException(
                    "Only CSV files are supported."
            );
        }
    }

    private CsvTable parseCsv(MultipartFile file) throws IOException {

        String csvContent = new String(
                file.getBytes(),
                StandardCharsets.UTF_8
        );

        return CsvTable.parse(csvContent);
    }

    private JsonNode parseSchema(String payloadSchema) throws IOException {

        if (payloadSchema == null || payloadSchema.isBlank()) {
            return null;
        }

        return objectMapper.readTree(payloadSchema);
    }
}
