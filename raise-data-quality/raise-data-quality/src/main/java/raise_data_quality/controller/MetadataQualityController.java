package raise_data_quality.controller;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import raise_data_quality.quality.CsvTable;
import raise_data_quality.quality.QualityChecker;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

@RestController
@RequestMapping("/api/metadata")
@CrossOrigin(origins = "http://localhost:5173")
public class MetadataQualityController {

    private final QualityChecker qualityChecker;
    private final ObjectMapper objectMapper;

    public MetadataQualityController(
            QualityChecker qualityChecker,
            ObjectMapper objectMapper) {

        this.qualityChecker = qualityChecker;
        this.objectMapper = objectMapper;
    }

    public record QualityResponse(
            String filename,
            String mode,
            QualityChecker.Result result
    ) {}

    @PostMapping("/quality-check")
    public QualityResponse qualityCheck(
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "madmp", required = false)
            MultipartFile madmp
    ) throws IOException {

        // 1. Validate CSV file.
        if (file.isEmpty()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "The uploaded CSV file is empty."
            );
        }

        String filename = file.getOriginalFilename();

        if (filename == null ||
                !filename.toLowerCase(Locale.ROOT).endsWith(".csv")) {

            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Only CSV files are supported."
            );
        }

        // 2. Parse CSV.
        String content = new String(
                file.getBytes(),
                StandardCharsets.UTF_8
        );

        CsvTable table;

        try {
            table = CsvTable.parse(content);
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    e.getMessage(),
                    e
            );
        }

        if (table.rows().isEmpty()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "The CSV contains no data rows."
            );
        }

        // 3. No maDMP: use data-based checks.
        if (madmp == null || madmp.isEmpty()) {

            QualityChecker.Result result =
                    qualityChecker.checkWithoutSchema(table);

            return new QualityResponse(
                    filename,
                    "without_maDMP",
                    result
            );
        }

        // 4. maDMP provided: parse its JSON.
        JsonNode root;

        try {
            root = objectMapper.readTree(madmp.getBytes());
        } catch (Exception e) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "The maDMP file is not valid JSON.",
                    e
            );
        }

        JsonNode schema = findPayloadSchema(root);

        if (schema == null || !schema.has("properties")) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "No payload_schema with properties was found in the maDMP."
            );
        }

        // 5. Match CSV columns to schema fields by name.
        List<QualityChecker.ColumnInfo> infos =
                createColumnInfos(table, schema);

        // 6. Run the existing schema-based checker.
        QualityChecker.Result result =
                qualityChecker.check(table, schema, infos);

        return new QualityResponse(
                filename,
                "with_maDMP",
                result
        );
    }


    private List<QualityChecker.ColumnInfo> createColumnInfos(
            CsvTable table,
            JsonNode schema) {

        List<QualityChecker.ColumnInfo> infos = new ArrayList<>();

        JsonNode properties = schema.path("properties");

        for (String column : table.header()) {
            String matchedField = null;
            JsonNode matchedRule = null;

            for (var entry : properties.properties()) {
                String field = entry.getKey();

                if (normalize(column).equals(normalize(field))) {
                    matchedField = field;
                    matchedRule = entry.getValue();
                    break;
                }
            }

            String role = inferSchemaRole(column, matchedRule);

            infos.add(new QualityChecker.ColumnInfo(
                    column,
                    role,
                    matchedField,
                    matchedField == null ? 0.0 : 1.0
            ));
        }

        return infos;
    }



    private String inferSchemaRole(
            String column,
            JsonNode rule) {

        String name = column.toLowerCase(Locale.ROOT);

        if (name.equals("id")
                || name.endsWith("_id")
                || column.endsWith("Id")
                || name.contains("identifier")
                || name.contains("uuid")) {
            return "identifier";
        }

        if (rule == null || rule.isMissingNode()) {
            return "text";
        }

        String type = rule.path("type").asText("");

        if (type.equals("number") || type.equals("integer")) {
            return "measurement";
        }

        if (rule.path("format").asText("").equals("date")) {
            return "date";
        }

        if (rule.path("enum").isArray()) {
            return "category";
        }

        return "text";
    }


    private String normalize(String value) {

        String normalized = value
                .toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]", "");

        // Allows SepalLengthCm to match sepal_length.
        if (normalized.endsWith("cm")) {
            normalized = normalized.substring(
                    0,
                    normalized.length() - 2
            );
        }

        return normalized;
    }


    private JsonNode findPayloadSchema(JsonNode node) {

        if (node == null || !node.isObject()) {
            return null;
        }

        if (node.has("payload_schema")
                && node.path("payload_schema").isObject()) {

            return node.path("payload_schema");
        }

        // Also accept a schema supplied directly.
        if (node.has("properties")) {
            return node;
        }

        var fields = node.properties();

        for (var entry : fields) {

            JsonNode result = findPayloadSchema(entry.getValue());

            if (result != null) {
                return result;
            }
        }

        return null;
    }
}
