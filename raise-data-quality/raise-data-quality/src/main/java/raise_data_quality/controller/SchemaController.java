package raise_data_quality.controller;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import raise_data_quality.dto.MetadataDiscoveryResult;
import raise_data_quality.dto.SchemaSuggestion;
import raise_data_quality.quality.CsvTable;
import raise_data_quality.service.discovery.MetadataDiscoveryService;
import raise_data_quality.service.schema.SchemaGenerationService;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Step 2–5 of the flow:
 *   discovery → (if no maDMP) AI suggestion → Java check → user confirms.
 *
 * After confirmation the frontend sends the (possibly edited) madmp
 * as the "madmp" file to /api/metadata/quality-check.
 */
@RestController
@RequestMapping("/api/schema")
@CrossOrigin(origins = "http://localhost:5173")
public class SchemaController {

    private final MetadataDiscoveryService discoveryService;
    private final SchemaGenerationService generationService;
    private final ObjectMapper objectMapper;

    public SchemaController(
            MetadataDiscoveryService discoveryService,
            SchemaGenerationService generationService,
            ObjectMapper objectMapper
    ) {
        this.discoveryService = discoveryService;
        this.generationService = generationService;
        this.objectMapper = objectMapper;
    }

    @PostMapping(value = "/suggest", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public SchemaSuggestion suggest(
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "doi", required = false) String doi,
            @RequestPart(value = "madmp", required = false) MultipartFile madmpFile
    ) throws IOException {

        // 1. the CSV
        String filename = file.getOriginalFilename();
        if (file.isEmpty() || filename == null
                || !filename.toLowerCase(Locale.ROOT).endsWith(".csv")) {
            throw new IllegalArgumentException("A non-empty CSV file is required.");
        }
        CsvTable table = CsvTable.parse(new String(file.getBytes(), StandardCharsets.UTF_8));
        if (table.rows().isEmpty()) {
            throw new IllegalArgumentException("The CSV contains no data rows.");
        }

        // 2. an uploaded maDMP, if any
        JsonNode uploaded = null;
        if (madmpFile != null && !madmpFile.isEmpty()) {
            try {
                uploaded = objectMapper.readTree(madmpFile.getBytes());
            } catch (RuntimeException e) {
                throw new IllegalArgumentException("The maDMP file is not valid JSON.");
            }
        }

        // 3. metadata discovery (repository, uploaded file)
        List<String> warnings = new ArrayList<>();
        MetadataDiscoveryResult discovery = null;
        try {
            discovery = discoveryService.discover(doi, uploaded);
            warnings.addAll(discovery.warnings());
        } catch (RuntimeException e) {
            warnings.add("Metadata discovery failed (" + e.getMessage() + ").");
        }

        if (discovery != null && discovery.madmpFound()) {
            return SchemaSuggestion.discovered(discovery.payloadSchema(), warnings);
        }

        // 4. no maDMP: the AI suggests one, using whatever metadata was found
        String title = discovery == null ? null : discovery.title();
        String description = discovery == null ? null : discovery.description();

        try {
            return generationService.suggest(filename, table, title, description, doi, warnings);
        } catch (RuntimeException e) {
            warnings.add("The AI could not suggest a maDMP (" + e.getMessage()
                    + "). Only the checks without maDMP can be done.");
            return SchemaSuggestion.none(warnings);
        }
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, String>> badRequest(IllegalArgumentException e) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(Map.of("error", e.getMessage()));
    }
}