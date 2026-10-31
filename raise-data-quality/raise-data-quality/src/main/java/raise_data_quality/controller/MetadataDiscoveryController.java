
package raise_data_quality.controller;

import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import raise_data_quality.dto.MetadataDiscoveryResult;
import raise_data_quality.quality.CsvTable;
import raise_data_quality.service.ai.MetadataAnalysisService;
import raise_data_quality.service.ai.SchemaSuggestionService;
import raise_data_quality.service.discovery.MetadataDiscoveryService;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

@RestController
@RequestMapping("/api/metadata")
public class MetadataDiscoveryController {

    private final MetadataDiscoveryService discoveryService;
    private final MetadataAnalysisService metadataAnalysisService;
    private final SchemaSuggestionService schemaSuggestionService;
    private final ObjectMapper objectMapper;

    public MetadataDiscoveryController(
            MetadataDiscoveryService discoveryService,
            MetadataAnalysisService metadataAnalysisService,
            SchemaSuggestionService schemaSuggestionService,
            ObjectMapper objectMapper
    ) {
        this.discoveryService = discoveryService;
        this.metadataAnalysisService = metadataAnalysisService;
        this.schemaSuggestionService = schemaSuggestionService;
        this.objectMapper = objectMapper;
    }

    @PostMapping(
            value = "/discover",
            consumes = MediaType.MULTIPART_FORM_DATA_VALUE
    )
    public MetadataDiscoveryResult discover(
            @RequestParam(required = false) String doi,
            @RequestParam(required = false) String query,
            @RequestPart(value = "madmp", required = false)
            MultipartFile madmpFile,
            @RequestPart(value = "file", required = false)
            MultipartFile csvFile
    ) throws IOException {

        // 1. Read an optional uploaded maDMP.
        JsonNode uploadedMadmp = null;

        if (madmpFile != null && !madmpFile.isEmpty()) {
            uploadedMadmp = objectMapper.readTree(
                    madmpFile.getInputStream()
            );
        }

        // 2. Read and profile the optional CSV.
        CsvTable table = null;
        String filename = null;
        String profileJson = null;

        if (csvFile != null && !csvFile.isEmpty()) {

            validateCsvFile(csvFile);

            filename = csvFile.getOriginalFilename() == null
                    ? "dataset.csv"
                    : csvFile.getOriginalFilename();

            table = parseCsv(csvFile);

            profileJson = metadataAnalysisService.createProfileJson(
                    filename,
                    table
            );
        }

        // 3. Search Zenodo and retrieve existing metadata.
        MetadataDiscoveryResult discovery = discoveryService.discover(
                doi,
                query,
                uploadedMadmp,
                profileJson
        );

        // 4. If a valid maDMP schema exists, use it.
        // Otherwise, continue with the AI fallback.
        if (table == null || discovery.madmpFound()) {
            return discovery;
        }

        try {
            // 5. Analyze the dataset using AI.
            JsonNode metadataAnalysis =
                    metadataAnalysisService.analyze(
                            filename,
                            table,
                            discovery.title(),
                            discovery.description(),
                            discovery.payloadSchema()
                    );

            // 6. Generate a suggested payload schema.
            JsonNode schemaSuggestion =
                    schemaSuggestionService.suggest(
                            filename,
                            table,
                            metadataAnalysis
                    );

            JsonNode suggestedPayloadSchema =
                    schemaSuggestion.path("payload_schema");

            List<String> warnings =
                    new ArrayList<>(discovery.warnings());

            if (!suggestedPayloadSchema.isObject()) {
                warnings.add(
                        "AI metadata analysis completed, but no valid "
                                + "payload_schema was generated."
                );

                suggestedPayloadSchema = null;
            } else {
                warnings.add(
                        "No suitable maDMP was found. "
                                + "A payload_schema was suggested by AI "
                                + "and requires user review."
                );
            }

            // 7. Return the original discovery information
            // together with the AI-generated results.
            return new MetadataDiscoveryResult(
                    discovery.metadataFound(),
                    discovery.madmpFound(),
                    discovery.repository(),
                    discovery.recordId(),
                    discovery.doi(),
                    discovery.title(),
                    discovery.description(),
                    discovery.recordUrl(),
                    suggestedPayloadSchema,
                    warnings,
                    metadataAnalysis,
                    schemaSuggestion,
                    suggestedPayloadSchema != null
                            ? "AI_SUGGESTED"
                            : discovery.schemaSource()
            );

        } catch (RuntimeException exception) {

            List<String> warnings =
                    new ArrayList<>(discovery.warnings());

            warnings.add(
                    "AI metadata analysis or schema suggestion failed: "
                            + exception.getMessage()
            );

            return new MetadataDiscoveryResult(
                    discovery.metadataFound(),
                    discovery.madmpFound(),
                    discovery.repository(),
                    discovery.recordId(),
                    discovery.doi(),
                    discovery.title(),
                    discovery.description(),
                    discovery.recordUrl(),
                    discovery.payloadSchema(),
                    warnings,
                    null,
                    null,
                    discovery.schemaSource()
            );
        }
    }

    private void validateCsvFile(MultipartFile file) {
        if (file.getOriginalFilename() == null
                || !file.getOriginalFilename()
                .toLowerCase()
                .endsWith(".csv")) {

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
}
