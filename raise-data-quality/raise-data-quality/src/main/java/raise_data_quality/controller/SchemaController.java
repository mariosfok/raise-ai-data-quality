package raise_data_quality.controller;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import raise_data_quality.dto.ApiErrorResponse;
import raise_data_quality.dto.SchemaSuggestion;
import raise_data_quality.quality.CsvTable;
import raise_data_quality.service.analyst.AnalystSessionService;
import raise_data_quality.service.analyst.SessionExpiredException;
import raise_data_quality.service.analyst.model.AnalystSession;
import raise_data_quality.service.schema.SchemaGenerationService;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@RestController
@RequestMapping("/api/schema")
// Allow requests from local dev servers and Docker/Nginx origins on localhost or 127.0.0.1
@CrossOrigin(originPatterns = {
        "http://localhost",
        "http://localhost:*",
        "http://127.0.0.1",
        "http://127.0.0.1:*"
})
public class SchemaController {

    private final SchemaGenerationService generationService;
    private final AnalystSessionService sessionService;
    private final ObjectMapper objectMapper;

    public SchemaController(
            SchemaGenerationService generationService,
            AnalystSessionService sessionService,
            ObjectMapper objectMapper
    ) {
        this.generationService = generationService;
        this.sessionService = sessionService;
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

        String csvContent = new String(file.getBytes(), StandardCharsets.UTF_8);
        return suggestFromCsvContent(filename, csvContent, madmpFile);
    }

    /**
     * Generates a maDMP schema suggestion directly from an active Quality Inspector session
     * stored on disk (works for both uploaded CSVs and JDBC-extracted database tables).
     */
    @PostMapping("/suggest/session/{sessionId}")
    public SchemaSuggestion suggestForSession(
            @PathVariable String sessionId,
            @RequestParam(value = "madmp", required = false) MultipartFile madmpFile
    ) throws IOException {

        AnalystSession session = sessionService.getSession(sessionId);
        Path csvPath = session.getCsvPath();
        if (csvPath == null || !Files.exists(csvPath)) {
            throw new SessionExpiredException(
                    "Dataset file is no longer available on disk. Please upload the dataset again."
            );
        }

        String csvContent = Files.readString(csvPath, StandardCharsets.UTF_8);
        return suggestFromCsvContent(session.getFilename(), csvContent, madmpFile);
    }

    // Shared pipeline for both direct uploads and active session datasets
    private SchemaSuggestion suggestFromCsvContent(
            String filename,
            String csvContent,
            MultipartFile madmpFile
    ) throws IOException {
        CsvTable table = CsvTable.parse(csvContent);
        if (table.rows().isEmpty()) {
            throw new IllegalArgumentException("The CSV contains no data rows.");
        }

        List<String> warnings = new ArrayList<>();

        // 1. If the user attached an existing maDMP file, extract its payload_schema directly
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

        // 2. Otherwise, generate a maDMP schema suggestion from the CSV via AI (with profile fallback)
        try {
            return generationService.suggest(filename, table, null, null, null, warnings);
        } catch (RuntimeException e) {
            warnings.add("The AI could not suggest a maDMP (" + e.getMessage()
                    + "). Generated a baseline schema from the CSV column profile instead.");
            return generationService.suggestFromProfileFallback(filename, table, null, null, null, warnings);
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

    @ExceptionHandler(SessionExpiredException.class)
    public ResponseEntity<ApiErrorResponse> sessionExpired(SessionExpiredException e) {
        return ResponseEntity.status(HttpStatus.GONE).body(
                new ApiErrorResponse("SESSION_EXPIRED", e.getMessage(), "spring-boot", false)
        );
    }
}