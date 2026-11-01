
package raise_data_quality.controller;

import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import raise_data_quality.quality.CsvTable;
import raise_data_quality.quality.QualityChecker;
import raise_data_quality.service.AiService;
import raise_data_quality.service.discovery.MetadataParserService;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@RestController
@RequestMapping("/api/metadata")
@CrossOrigin(origins = "http://localhost:5173")
public class QualityCheckController {

    private final QualityChecker qualityChecker;
    private final MetadataParserService metadataParser;
    private final AiService aiService;
    private final ObjectMapper objectMapper;

    public QualityCheckController(
            QualityChecker qualityChecker,
            MetadataParserService metadataParser,
            AiService aiService,
            ObjectMapper objectMapper
    ) {
        this.qualityChecker = qualityChecker;
        this.metadataParser = metadataParser;
        this.aiService = aiService;
        this.objectMapper = objectMapper;
    }

    @PostMapping(
            value = "/quality-check",
            consumes = MediaType.MULTIPART_FORM_DATA_VALUE
    )
    public QualityChecker.Result check(
            @RequestParam("file") MultipartFile file,
            @RequestPart("madmp") MultipartFile madmpFile
    ) throws IOException {

        // 1. Read CSV
        if (file.isEmpty() || madmpFile.isEmpty()) {
            throw new IllegalArgumentException(
                    "Both CSV and maDMP files are required."
            );
        }

        String csvContent = new String(
                file.getBytes(),
                StandardCharsets.UTF_8
        );

        CsvTable table = CsvTable.parse(csvContent);

        // 2. Read maDMP
        JsonNode madmp = objectMapper.readTree(madmpFile.getBytes());

        // 3. Extract payload_schema
        JsonNode schema = metadataParser.findPayloadSchema(madmp);

        if (schema == null || !schema.path("properties").isObject()) {
            throw new IllegalArgumentException(
                    "No valid payload_schema was found in the maDMP."
            );
        }

        // 4. Ask AI to match CSV columns with schema fields
        String matchingResponse = aiService.describeColumns(
                objectMapper.writeValueAsString(table.summary()),
                schema.toString()
        );

        JsonNode matchingJson = objectMapper.readTree(matchingResponse);

        // 5. Convert AI matches into QualityChecker input
        List<QualityChecker.ColumnInfo> columnInfos =
                buildColumnInfos(matchingJson, table, schema);

        // 6. Run deterministic quality checks
        return qualityChecker.check(
                table,
                schema,
                columnInfos
        );
    }

    private List<QualityChecker.ColumnInfo> buildColumnInfos(
            JsonNode matchingJson,
            CsvTable table,
            JsonNode schema
    ) {

        List<QualityChecker.ColumnInfo> result = new ArrayList<>();
        Set<String> usedFields = new HashSet<>();

        JsonNode columns = matchingJson.path("columns");

        for (String csvColumn : table.header()) {

            JsonNode match = null;

            for (JsonNode candidate : columns) {
                if (candidate.path("column").asText()
                        .equals(csvColumn)) {
                    match = candidate;
                    break;
                }
            }

            String role = "text";
            String field = null;
            double confidence = 0.0;

            if (match != null) {

                String suggestedRole =
                        match.path("role").asText("text");

                if (Set.of(
                        "identifier",
                        "measurement",
                        "category",
                        "date",
                        "text"
                ).contains(suggestedRole)) {
                    role = suggestedRole;
                }

                String suggestedField =
                        match.path("schemaField").asText("");

                confidence =
                        match.path("confidence").asDouble(0.0);

                boolean validField =
                        !suggestedField.isBlank()
                                && schema.path("properties")
                                .has(suggestedField);

                // Keep only confident, one-to-one matches
                if (validField
                        && confidence >= 0.80
                        && usedFields.add(suggestedField)) {
                    field = suggestedField;
                }
            }

            result.add(new QualityChecker.ColumnInfo(
                    csvColumn,
                    role,
                    field,
                    confidence
            ));
        }

        return result;
    }
}
