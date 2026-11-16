package raise_data_quality.controller;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import raise_data_quality.dto.SchemaSuggestion;
import raise_data_quality.quality.CsvTable;
import raise_data_quality.service.schema.SchemaGenerationService;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@RestController
@RequestMapping("/api/schema")
@CrossOrigin(origins = "http://localhost:5173")
public class SchemaController {

    private final SchemaGenerationService generationService;
    private final ObjectMapper objectMapper;

    public SchemaController(
            SchemaGenerationService generationService,
            ObjectMapper objectMapper
    ) {
        this.generationService = generationService;
        this.objectMapper = objectMapper;
    }

    @PostMapping(value = "/suggest", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public SchemaSuggestion suggest(
            @RequestParam("file") MultipartFile file,
            @RequestPart(value = "madmp", required = false) MultipartFile madmpFile
    ) throws IOException {

        String filename = file.getOriginalFilename();
        if (file.isEmpty() || filename == null
                || !filename.toLowerCase(Locale.ROOT).endsWith(".csv")) {
            throw new IllegalArgumentException("A non-empty CSV file is required.");
        }

        CsvTable table = CsvTable.parse(new String(file.getBytes(), StandardCharsets.UTF_8));
        if (table.rows().isEmpty()) {
            throw new IllegalArgumentException("The CSV contains no data rows.");
        }

        List<String> warnings = new ArrayList<>();

        // 1. If the user already uploaded a maDMP file, extract its payload_schema directly
        if (madmpFile != null && !madmpFile.isEmpty()) {
            JsonNode uploaded;
            try {
                uploaded = objectMapper.readTree(madmpFile.getBytes());
            } catch (RuntimeException e) {
                throw new IllegalArgumentException("The maDMP file is not valid JSON.");
            }

            JsonNode payloadSchema = findPayloadSchema(uploaded);
            if (isValidPayloadSchema(payloadSchema)) {
                return SchemaSuggestion.discovered(payloadSchema, warnings);
            }
            warnings.add("The uploaded maDMP contains no valid payload_schema; generating a suggestion from the CSV instead.");
        }

        // 2. Otherwise, generate a maDMP schema suggestion directly from the CSV via AI
        try {
            return generationService.suggest(filename, table, null, null, null, warnings);
        } catch (RuntimeException e) {
            warnings.add("The AI could not suggest a maDMP (" + e.getMessage()
                    + "). Only checks without maDMP can be performed.");
            return SchemaSuggestion.none(warnings);
        }
    }

    private JsonNode findPayloadSchema(JsonNode document) {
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

    private boolean isValidPayloadSchema(JsonNode schema) {
        if (schema == null || !schema.isObject() || !"object".equals(schema.path("type").asText())) {
            return false;
        }
        JsonNode properties = schema.path("properties");
        return properties.isObject() && !properties.isEmpty();
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Object> badRequest(IllegalArgumentException e) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(Map.of("error", e.getMessage()));
    }
}